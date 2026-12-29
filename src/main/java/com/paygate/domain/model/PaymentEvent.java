package com.paygate.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Integration event. {@code eventId} is unique per emission and is what consumers use to
 * detect redelivery (Kafka is "at least once": the same message can arrive twice).
 */
public record PaymentEvent(
        String eventId,
        PaymentEventType type,
        String paymentId,
        String idempotencyKey,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        String traceId,
        Instant occurredAt) {

    public PaymentEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(paymentId, "paymentId");
    }

    public static PaymentEvent of(String eventId, PaymentEventType type, Payment payment, Instant occurredAt) {
        return new PaymentEvent(eventId, type, payment.id(), payment.idempotencyKey(), payment.amount(),
                payment.currency(), payment.status(), payment.traceId(), occurredAt);
    }
}
