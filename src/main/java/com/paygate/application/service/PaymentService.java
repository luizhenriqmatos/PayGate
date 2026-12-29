package com.paygate.application.service;

import com.paygate.application.port.in.CreatePaymentUseCase;
import com.paygate.application.port.in.GetPaymentUseCase;
import com.paygate.application.port.in.ProcessPaymentEventUseCase;
import com.paygate.application.port.in.RecoverPaymentsUseCase;
import com.paygate.application.port.out.BankGateway;
import com.paygate.application.port.out.PaymentEventPublisher;
import com.paygate.application.port.out.PaymentEventPublisher.EventPublicationException;
import com.paygate.application.port.out.PaymentMetrics;
import com.paygate.application.port.out.PaymentRepository;
import com.paygate.domain.exception.DuplicatePaymentException;
import com.paygate.domain.exception.IdempotencyConflictException;
import com.paygate.domain.exception.PaymentNotFoundException;
import com.paygate.domain.model.BankDecision;
import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentEvent;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import com.paygate.application.port.out.PaymentCommit;
import java.time.Instant;
import java.util.Optional;

/**
 * Application core. Plain Java: no Spring annotations, so it is unit-tested with Mockito
 * and wired in {@code UseCaseConfig}.
 */
public class PaymentService implements CreatePaymentUseCase, GetPaymentUseCase,
        ProcessPaymentEventUseCase, RecoverPaymentsUseCase {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentCommit commit;
    private final PaymentRepository repository;
    private final PaymentEventPublisher publisher;
    private final BankGateway bank;
    private final PaymentMetrics metrics;
    private final Clock clock;
    private final IdGenerator ids;
    private final RecoveryPolicy recoveryPolicy;

    public PaymentService(PaymentRepository repository, PaymentEventPublisher publisher, BankGateway bank,
                          PaymentMetrics metrics, Clock clock, IdGenerator ids, RecoveryPolicy recoveryPolicy, PaymentCommit commit) {
        this.commit = commit;
        this.repository = repository;
        this.publisher = publisher;
        this.bank = bank;
        this.metrics = metrics;
        this.clock = clock;
        this.ids = ids;
        this.recoveryPolicy = recoveryPolicy;
    }

    // ---------------------------------------------------------------- create

    @Override
    public CreatePaymentResult create(CreatePaymentCommand command) {
        String fingerprint = Payment.fingerprint(command.paymentId(), command.amount(), command.currency());

        Optional<CreatePaymentResult> replay = replayIfKnown(command.idempotencyKey(), fingerprint);
        if (replay.isPresent()) {
            return replay.get();
        }

        String paymentId = command.paymentId() != null ? command.paymentId() : ids.newPaymentId();
        Optional<Payment> sameId = repository.findById(paymentId);
        if (sameId.isPresent()) {
            // A concurrent request with the same key may have committed between the two lookups.
            if (sameId.get().idempotencyKey().equals(command.idempotencyKey())) {
                return replay(sameId.get(), fingerprint);
            }
            throw new IdempotencyConflictException(
                    "paymentId %s already exists under a different Idempotency-Key".formatted(paymentId));
        }

        Instant now = clock.instant();
        Payment payment = Payment.request(paymentId, command.idempotencyKey(), command.amount(),
                command.currency(), fingerprint, command.traceId(), now);
        Payment initial = payment;
        PaymentEvent request = event(PaymentEventType.PAYMENT_REQUESTED, initial);
        try {
            payment = commit.store(() -> repository.insert(initial), request);
        } catch (DuplicatePaymentException race) {
            // Two identical requests arrived at the same time; the other one won the insert.
            return replayIfKnown(command.idempotencyKey(), fingerprint).orElseThrow(() ->
                    new IdempotencyConflictException("paymentId %s already exists".formatted(paymentId)));
        }
        metrics.statusReached(PaymentStatus.PROCESSING);

        try {
            long offset = publish(request);
            return CreatePaymentResult.accepted(payment, offset);
        } catch (EventPublicationException e) {
            log.warn("Payment {} committed, delivery pending", payment.id());
            return CreatePaymentResult.accepted(payment, null);
        }
    }

    private Optional<CreatePaymentResult> replayIfKnown(String idempotencyKey, String fingerprint) {
        return repository.findByIdempotencyKey(idempotencyKey).map(existing -> replay(existing, fingerprint));
    }

    private CreatePaymentResult replay(Payment existing, String fingerprint) {
        if (!existing.matchesRequest(fingerprint)) {
            throw new IdempotencyConflictException("Idempotency-Key %s was already used with a different request"
                    .formatted(existing.idempotencyKey()));
        }
        metrics.idempotentReplay();
        return CreatePaymentResult.replayed(existing);
    }

    // ---------------------------------------------------------------- read

    @Override
    public Payment get(String paymentId) {
        return repository.findById(paymentId).orElseThrow(() -> new PaymentNotFoundException(paymentId));
    }

    // ---------------------------------------------------------------- consume

    @Override
    public void authorize(PaymentEvent requested) {
        PaymentEventType type = PaymentEventType.PAYMENT_REQUESTED;
        if (alreadyHandled(requested, type)) {
            return;
        }
        Payment payment = get(requested.paymentId());
        if (!payment.isAwaitingAuthorization()) {
            ignoreStale(requested, type, payment);
            return;
        }

        BankDecision decision = bank.authorize(payment);
        Instant now = clock.instant();
        switch (decision.outcome()) {
            case APPROVED -> {
                payment.authorize(decision.reference(), now);
                PaymentEvent outgoing = event(PaymentEventType.PAYMENT_AUTHORIZED, payment);
                commit.store(() -> repository.saveAndMarkEventProcessed(payment, requested.eventId(), type), outgoing);
                metrics.statusReached(PaymentStatus.AUTHORIZED);
                publishQuietly(outgoing);
            }
            case DECLINED -> {
                payment.reject(decision.reason(), now);
                PaymentEvent outgoing = event(PaymentEventType.PAYMENT_REJECTED, payment);
                commit.store(() -> repository.saveAndMarkEventProcessed(payment, requested.eventId(), type), outgoing);
                metrics.statusReached(PaymentStatus.REJECTED);
                publishQuietly(outgoing);
            }
            case UNAVAILABLE -> {
                payment.markPendingRetry(decision.reason(), now);
                repository.saveAndMarkEventProcessed(payment, requested.eventId(), type);
                metrics.statusReached(PaymentStatus.PENDING_RETRY);
                log.warn("Bank unavailable for {} ({}), parked as PENDING_RETRY", payment.id(), decision.reason());
            }
        }
        metrics.eventConsumed(type);
    }

    @Override
    public void settle(PaymentEvent authorized) {
        PaymentEventType type = PaymentEventType.PAYMENT_AUTHORIZED;
        if (alreadyHandled(authorized, type)) {
            return;
        }
        Payment payment = get(authorized.paymentId());
        if (!payment.isAwaitingSettlement()) {
            ignoreStale(authorized, type, payment);
            return;
        }

        BankDecision decision = bank.settle(payment);
        Instant now = clock.instant();
        if (decision.outcome() == BankDecision.Outcome.APPROVED) {
            payment.settle(now);
            PaymentEvent outgoing = event(PaymentEventType.PAYMENT_SETTLED, payment);
            commit.store(() -> repository.saveAndMarkEventProcessed(payment, authorized.eventId(), type), outgoing);
            metrics.statusReached(PaymentStatus.SETTLED);
            publishQuietly(outgoing);
        } else {
            payment.deferSettlement(decision.reason(), now);
            repository.saveAndMarkEventProcessed(payment, authorized.eventId(), type);
            log.warn("Settlement deferred for {} ({})", payment.id(), decision.reason());
        }
        metrics.eventConsumed(type);
    }

    private boolean alreadyHandled(PaymentEvent event, PaymentEventType type) {
        if (repository.isEventProcessed(event.eventId())) {
            metrics.duplicateEventIgnored(type);
            log.info("Duplicate delivery of {} {} ignored", type.eventName(), event.eventId());
            return true;
        }
        return false;
    }

    private void ignoreStale(PaymentEvent event, PaymentEventType type, Payment payment) {
        repository.markEventProcessed(event.eventId(), payment.id(), type);
        metrics.duplicateEventIgnored(type);
        log.info("{} {} ignored: payment {} is already {}", type.eventName(), event.eventId(),
                payment.id(), payment.status());
    }

    // ---------------------------------------------------------------- recover

    @Override
    public int recoverStuckPayments() {
        Instant cutoff = clock.instant().minus(recoveryPolicy.staleAfter());
        int recovered = 0;

        for (Payment payment : repository.findStuck(PaymentStatus.PENDING_RETRY, cutoff, recoveryPolicy.batchSize())) {
            payment.requeue(clock.instant());
            recovered += reemit(PaymentEventType.PAYMENT_REQUESTED, payment);
        }
        for (Payment payment : repository.findStuck(PaymentStatus.PROCESSING, cutoff, recoveryPolicy.batchSize())) {
            payment.touch(clock.instant());
            recovered += reemit(PaymentEventType.PAYMENT_REQUESTED, payment);
        }
        for (Payment payment : repository.findStuck(PaymentStatus.AUTHORIZED, cutoff, recoveryPolicy.batchSize())) {
            payment.touch(clock.instant());
            recovered += reemit(PaymentEventType.PAYMENT_AUTHORIZED, payment);
        }

        if (recovered > 0) {
            metrics.paymentsRecovered(recovered);
            log.info("Recovery re-emitted {} payment event(s)", recovered);
        }
        return recovered;
    }

    private int reemit(PaymentEventType type, Payment payment) {
        try {
            PaymentEvent outgoing = event(type, payment);
            commit.store(() -> repository.save(payment), outgoing);
            publish(outgoing);
            return 1;
        } catch (EventPublicationException e) {
            log.warn("Recovery could not publish {} for {}", type.eventName(), payment.id(), e);
            return 0;
        }
    }

    // ---------------------------------------------------------------- publish helpers

    private PaymentEvent event(PaymentEventType type, Payment payment) {
        return PaymentEvent.of(ids.newEventId(), type, payment, clock.instant());
    }

    private long publish(PaymentEvent event) {
        PaymentEventType type = event.type();
        try {
            long offset = publisher.publish(event);
            metrics.eventPublished(type);
            return offset;
        } catch (EventPublicationException e) {
            metrics.eventPublicationFailed(type);
            throw e;
        }
    }

    private void publishQuietly(PaymentEvent event) {
        try {
            publish(event);
        } catch (EventPublicationException e) {
            log.warn("Delivery pending for {}", event.eventId());
        }
    }
}
