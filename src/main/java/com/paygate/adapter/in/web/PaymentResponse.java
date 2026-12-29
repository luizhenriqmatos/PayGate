package com.paygate.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.paygate.domain.model.Payment;

import java.math.BigDecimal;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaymentResponse(
        String paymentId,
        String idempotencyKey,
        String status,
        BigDecimal amount,
        String currency,
        String authorizationCode,
        String failureReason,
        String traceId,
        Long kafkaOffset,
        Boolean replayed,
        Instant createdAt,
        Instant updatedAt) {

    static PaymentResponse of(Payment p) {
        return of(p, null, null);
    }

    static PaymentResponse of(Payment p, Long kafkaOffset, Boolean replayed) {
        return new PaymentResponse(p.id(), p.idempotencyKey(), p.status().name(), p.amount(), p.currency(),
                p.authorizationCode(), p.failureReason(), p.traceId(), kafkaOffset, replayed,
                p.createdAt(), p.updatedAt());
    }
}
