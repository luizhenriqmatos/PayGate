package com.paygate.it;

import com.paygate.adapter.out.bank.BankUnavailableException;
import com.paygate.adapter.out.messaging.Outbox;
import com.paygate.application.port.out.PaymentRepository;
import com.paygate.domain.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class DeliveryIT extends AbstractIntegrationTest {
    @Autowired Outbox outbox;
    @Autowired PaymentRepository repository;

    @Test
    void providerCommitSurvivesLostReply() {
        String id = uniqueKey("lost");
        bankClient.loseNextApproval();
        assertThatThrownBy(() -> bankClient.authorize(id, BigDecimal.TEN, "BRL"))
                .isInstanceOf(BankUnavailableException.class);
        String recorded = jdbc.queryForObject("select reference from simulated_bank where payment_id=?", String.class, id);
        assertThat(bankClient.authorize(id, BigDecimal.TEN, "BRL").reference()).isEqualTo(recorded);
        assertThatThrownBy(() -> bankClient.authorize(id, BigDecimal.ONE, "BRL"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void concurrentRecoveryUsesOneBankResult() throws Exception {
        String id = uniqueKey("race");
        var start = new CyclicBarrier(2);
        Callable<BankDecision> call = () -> {
            start.await(5, TimeUnit.SECONDS);
            return bankClient.authorize(id, BigDecimal.ONE, "BRL");
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(call);
            var b = pool.submit(call);
            assertThat(a.get(10, TimeUnit.SECONDS)).isEqualTo(b.get(10, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("select count(*) from simulated_bank where payment_id=?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void failedOutboxWriteRollsBackPayment() {
        String id = uniqueKey("rollback");
        Payment p = Payment.request(id, id, BigDecimal.ONE, "BRL", "fp", "trace", Instant.now());
        PaymentEvent invalid = PaymentEvent.of("x".repeat(65), PaymentEventType.PAYMENT_REQUESTED, p, Instant.now());
        assertThatThrownBy(() -> outbox.store(() -> repository.insert(p), invalid))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(repository.findById(id)).isEmpty();
    }

    @Test
    void concurrentRelaysRecoverSkippedImmediatePublish() throws Exception {
        String id = uniqueKey("relay");
        Payment p = Payment.request(id, id, BigDecimal.ONE, "BRL", "fp", "trace", Instant.now());
        PaymentEvent e = PaymentEvent.of(UUID.randomUUID().toString(), PaymentEventType.PAYMENT_REQUESTED, p, Instant.now());
        outbox.store(() -> repository.insert(p), e);
        var start = new CyclicBarrier(2);
        Callable<Void> run = () -> {
            start.await(5, TimeUnit.SECONDS);
            outbox.drain();
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(run);
            var second = pool.submit(run);
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        }
        awaitStatus(id, "SETTLED");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select attempts from payment_outbox where event_id=?", Integer.class, e.eventId())).isEqualTo(1));
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select count(*) from payment_outbox where payment_id=? and sent_at is not null",
                Integer.class, id)).isEqualTo(3));
        assertThat(http.getForObject("/api/v1/simulation/operations", String.class)).contains(id);
    }
}
