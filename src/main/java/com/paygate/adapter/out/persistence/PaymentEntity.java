package com.paygate.adapter.out.persistence;

import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "payments")
public class PaymentEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(nullable = false, precision = 17, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "authorization_code", length = 64)
    private String authorizationCode;

    @Column(name = "failure_reason", length = 120)
    private String failureReason;

    @Column(name = "trace_id", length = 64)
    private String traceId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Optimistic locking: an update based on a stale read fails instead of overwriting. */
    @Version
    private Long version;

    protected PaymentEntity() {
    }

    static PaymentEntity fromDomain(Payment payment) {
        PaymentEntity entity = new PaymentEntity();
        entity.id = payment.id();
        entity.idempotencyKey = payment.idempotencyKey();
        entity.amount = payment.amount();
        entity.currency = payment.currency();
        entity.status = payment.status();
        entity.requestFingerprint = payment.requestFingerprint();
        entity.authorizationCode = payment.authorizationCode();
        entity.failureReason = payment.failureReason();
        entity.traceId = payment.traceId();
        entity.createdAt = payment.createdAt();
        entity.updatedAt = payment.updatedAt();
        entity.version = payment.version();
        return entity;
    }

    Payment toDomain() {
        return Payment.restore(id, idempotencyKey, amount, currency, requestFingerprint, traceId, status,
                authorizationCode, failureReason, createdAt, updatedAt, version);
    }
}
