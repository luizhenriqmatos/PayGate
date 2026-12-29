package com.paygate.adapter.out.messaging;

import com.paygate.application.port.out.*;
import com.paygate.domain.model.*;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Primary
public class Outbox implements PaymentCommit, PaymentEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(Outbox.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PaymentEventCodec codec;
    private final PaymentEventPublisher broker;

    public Outbox(JdbcTemplate db, TransactionTemplate tx, PaymentEventCodec codec,
                  @org.springframework.beans.factory.annotation.Qualifier("kafkaPaymentEventPublisher")
                  PaymentEventPublisher broker) {
        this.db = db;
        this.tx = tx;
        this.codec = codec;
        this.broker = broker;
    }

    @Override
    public Payment store(Supplier<Payment> write, PaymentEvent event) {
        return tx.execute(status -> {
            Payment saved = write.get();
            db.update("insert into payment_outbox(event_id,payment_id,kind,payload) values (?,?,?,?)",
                    event.eventId(), event.paymentId(), event.type().eventName(), codec.encode(event));
            return saved;
        });
    }

    // One row per transaction. A crash after the ack can resend the same event ID.
    @Override
    public long publish(PaymentEvent event) {
        try {
            Long offset = deliver(event.eventId());
            if (offset != null) return offset;
        } catch (RuntimeException failure) {
            throw new EventPublicationException("Outbox dispatch failed", failure);
        }
        throw new EventPublicationException("Queued for delivery", null);
    }

    private Long deliver(String id) {
        return tx.execute(status -> {
            var rows = db.queryForList("""
                    select payload,broker_offset from payment_outbox
                    where event_id=? and available_at<=clock_timestamp() for update skip locked
                    """, id);
            if (rows.isEmpty()) return null;
            var row = rows.getFirst();
            if (row.get("broker_offset") != null) return (Long) row.get("broker_offset");
            long offset;
            try {
                offset = broker.publish(codec.decode((String) row.get("payload")));
            } catch (RuntimeException failure) {
                db.update("""
                    update payment_outbox set attempts=attempts+1,
                    available_at=now()+interval '1 second' * power(2,least(attempts,6))
                    where event_id=?
                    """, id);
                log.warn("Deferred event {}", id, failure);
                return null;
            }
            db.update("update payment_outbox set sent_at=now(),broker_offset=?,attempts=attempts+1 where event_id=?",
                    offset, id);
            return offset;
        });
    }

    @Scheduled(fixedDelay = 750)
    public void drain() {
        var ids = db.queryForList("""
                select event_id from payment_outbox where sent_at is null and available_at<=now()
                order by available_at, event_id limit 25
                """, String.class);
        for (String id : ids) {
            try {
                deliver(id);
            } catch (RuntimeException failure) {
                // Each deliver() has its own transaction. A row/transaction failure
                // must not prevent later eligible events in this batch from running.
                // No acknowledgement is fabricated; the failed row remains retryable.
                log.warn("Outbox transaction failed for event {}", id, failure);
            }
        }
    }
}
