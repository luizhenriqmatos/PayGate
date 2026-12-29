package com.paygate.adapter.in.messaging;

import com.paygate.adapter.out.messaging.PaymentEventCodec;
import com.paygate.adapter.out.messaging.PaymentEventCodec.MalformedEventException;
import com.paygate.application.port.in.ProcessPaymentEventUseCase;
import com.paygate.domain.model.PaymentEvent;
import com.paygate.domain.model.PaymentEventType;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Inbound adapter: translates Kafka records into use-case calls. Exceptions thrown here are
 * handled by the container error handler (retries, then dead-letter topic).
 */
@Component
class PaymentEventListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListener.class);

    private final ProcessPaymentEventUseCase useCase;
    private final PaymentEventCodec codec;

    PaymentEventListener(ProcessPaymentEventUseCase useCase, PaymentEventCodec codec) {
        this.useCase = useCase;
        this.codec = codec;
    }

    @KafkaListener(id = "paygate-authorizer", groupId = "${paygate.kafka.consumer-groups.authorizer:paygate-authorizer}",
            topics = "${paygate.kafka.topics.requested:paygate.payments.requested}")
    void onPaymentRequested(ConsumerRecord<String, String> record) {
        useCase.authorize(decode(record, PaymentEventType.PAYMENT_REQUESTED));
    }

    @KafkaListener(id = "paygate-settlement", groupId = "${paygate.kafka.consumer-groups.settlement:paygate-settlement}",
            topics = "${paygate.kafka.topics.authorized:paygate.payments.authorized}")
    void onPaymentAuthorized(ConsumerRecord<String, String> record) {
        useCase.settle(decode(record, PaymentEventType.PAYMENT_AUTHORIZED));
    }

    private PaymentEvent decode(ConsumerRecord<String, String> record, PaymentEventType expected) {
        PaymentEvent event = codec.decode(record.value());
        if (event.type() != expected) {
            throw new MalformedEventException("Expected %s on %s but got %s"
                    .formatted(expected.eventName(), record.topic(), event.type().eventName()), null);
        }
        log.info("Consumed {} {} for {} (partition {}, offset {}, trace {})", event.type().eventName(),
                event.eventId(), event.paymentId(), record.partition(), record.offset(), event.traceId());
        return event;
    }
}
