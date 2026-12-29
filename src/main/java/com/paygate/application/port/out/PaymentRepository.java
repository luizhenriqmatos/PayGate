package com.paygate.application.port.out;

import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository {

    /** Inserts a new payment. @throws com.paygate.domain.exception.DuplicatePaymentException on id/key clash */
    Payment insert(Payment payment);

    /** Updates an existing payment (optimistic locking on version). */
    Payment save(Payment payment);

    /** Updates the payment and records the consumed event in a single transaction. */
    Payment saveAndMarkEventProcessed(Payment payment, String eventId, PaymentEventType eventType);

    void markEventProcessed(String eventId, String paymentId, PaymentEventType eventType);

    boolean isEventProcessed(String eventId);

    Optional<Payment> findById(String paymentId);

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /** Payments in {@code status} not updated since {@code updatedBefore}, oldest first. */
    List<Payment> findStuck(PaymentStatus status, Instant updatedBefore, int limit);
}
