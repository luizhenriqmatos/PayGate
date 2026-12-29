package com.paygate.adapter.out.persistence;

import com.paygate.application.port.out.PaymentRepository;
import com.paygate.domain.exception.DuplicatePaymentException;
import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Component
class PaymentPersistenceAdapter implements PaymentRepository {

    private final SpringDataPaymentRepository payments;
    private final SpringDataProcessedEventRepository processedEvents;
    private final Clock clock;

    PaymentPersistenceAdapter(SpringDataPaymentRepository payments,
                              SpringDataProcessedEventRepository processedEvents,
                              Clock clock) {
        this.payments = payments;
        this.processedEvents = processedEvents;
        this.clock = clock;
    }

    @Override
    public Payment insert(Payment payment) {
        if (payment.version() != null) {
            throw new IllegalArgumentException("insert expects a new payment, got version " + payment.version());
        }
        try {
            return payments.saveAndFlush(PaymentEntity.fromDomain(payment)).toDomain();
        } catch (DataIntegrityViolationException e) {
            throw new DuplicatePaymentException("Payment %s or its idempotency key already exists"
                    .formatted(payment.id()), e);
        }
    }

    @Override
    public Payment save(Payment payment) {
        if (payment.version() == null) {
            throw new IllegalArgumentException("save expects a persisted payment, use insert for " + payment.id());
        }
        // merge() of a detached entity: Hibernate compares the version and throws
        // ObjectOptimisticLockingFailureException when someone else updated the row first.
        return payments.saveAndFlush(PaymentEntity.fromDomain(payment)).toDomain();
    }

    @Override
    @Transactional
    public Payment saveAndMarkEventProcessed(Payment payment, String eventId, PaymentEventType eventType) {
        Payment saved = save(payment);
        markEventProcessed(eventId, payment.id(), eventType);
        return saved;
    }

    @Override
    @Transactional
    public void markEventProcessed(String eventId, String paymentId, PaymentEventType eventType) {
        processedEvents.saveAndFlush(new ProcessedEventEntity(eventId, paymentId, eventType.eventName(), clock.instant()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isEventProcessed(String eventId) {
        return processedEvents.existsById(eventId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Payment> findById(String paymentId) {
        return payments.findById(paymentId).map(PaymentEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Payment> findByIdempotencyKey(String idempotencyKey) {
        return payments.findByIdempotencyKey(idempotencyKey).map(PaymentEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Payment> findStuck(PaymentStatus status, Instant updatedBefore, int limit) {
        return payments.findStuck(status.name(), updatedBefore, PageRequest.of(0, limit)).stream()
                .map(PaymentEntity::toDomain)
                .toList();
    }
}
