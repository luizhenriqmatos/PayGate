package com.paygate.it;

import com.paygate.application.port.out.PaymentRepository;
import com.paygate.domain.exception.DuplicatePaymentException;
import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT-12..15 · PostgreSQL adapter: constraints, optimistic locking, atomicity, recovery query")
class PersistenceIT extends AbstractIntegrationTest {

    @Autowired PaymentRepository repository;

    private static final Instant BASE = Instant.parse("2020-01-01T00:00:00Z");

    private Payment newPayment(String id, String key, Instant at) {
        return Payment.request(id, key, new BigDecimal("12.34"), "BRL", "fp-" + id, "trace", at);
    }

    @Test
    @DisplayName("IT-12 · duplicate payment id or idempotency key is a DuplicatePaymentException")
    void uniqueConstraintsAreTranslated() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        repository.insert(newPayment("pay_a" + suffix, "key_a" + suffix, Instant.now()));

        assertThatThrownBy(() -> repository.insert(newPayment("pay_a" + suffix, "key_b" + suffix, Instant.now())))
                .isInstanceOf(DuplicatePaymentException.class);
        assertThatThrownBy(() -> repository.insert(newPayment("pay_b" + suffix, "key_a" + suffix, Instant.now())))
                .isInstanceOf(DuplicatePaymentException.class);
        assertThatThrownBy(() -> repository.insert(repository.findById("pay_a" + suffix).orElseThrow()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.save(newPayment("pay_c" + suffix, "key_c" + suffix, Instant.now())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("IT-13 · two writers from the same read: the second one fails (optimistic locking)")
    void staleWriteIsRefused() {
        String id = "pay_lock" + UUID.randomUUID().toString().substring(0, 8);
        repository.insert(newPayment(id, "key_" + id, Instant.now()));
        Payment readByA = repository.findById(id).orElseThrow();
        Payment readByB = repository.findById(id).orElseThrow();

        readByA.authorize("AUTH-A", Instant.now());
        Payment savedByA = repository.save(readByA);
        readByB.reject("LATE", Instant.now());

        assertThat(savedByA.version()).isEqualTo(readByB.version() + 1);
        assertThatThrownBy(() -> repository.save(readByB)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(repository.findById(id).orElseThrow().status()).isEqualTo(PaymentStatus.AUTHORIZED);
    }

    @Test
    @DisplayName("IT-14 · state change and processed-event marker commit together or not at all")
    void stateAndMarkerAreAtomic() {
        String id = "pay_atomic" + UUID.randomUUID().toString().substring(0, 8);
        String eventId = UUID.randomUUID().toString();
        repository.insert(newPayment(id, "key_" + id, Instant.now()));
        repository.markEventProcessed(eventId, id, PaymentEventType.PAYMENT_REQUESTED);
        assertThat(repository.isEventProcessed(eventId)).isTrue();

        Payment payment = repository.findById(id).orElseThrow();
        payment.authorize("AUTH", Instant.now());

        assertThatThrownBy(() -> repository.saveAndMarkEventProcessed(payment, eventId, PaymentEventType.PAYMENT_REQUESTED))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(repository.findById(id).orElseThrow().status())
                .as("rolled back together with the duplicate marker")
                .isEqualTo(PaymentStatus.PROCESSING);
    }

    @Test
    @DisplayName("IT-15 · recovery query: right status, older than cutoff, oldest first, limited")
    void findStuckSelectsOldestStalePayments() {
        String run = UUID.randomUUID().toString().substring(0, 6);
        for (int i = 0; i < 3; i++) {
            Payment p = newPayment("pay_old%d_%s".formatted(i, run), "key_old%d_%s".formatted(i, run),
                    BASE.plus(i, ChronoUnit.MINUTES));
            p.markPendingRetry("BANK_UNAVAILABLE", BASE.plus(i, ChronoUnit.MINUTES));
            repository.insert(p);
        }
        Payment recent = newPayment("pay_recent_" + run, "key_recent_" + run, BASE.plus(1, ChronoUnit.DAYS));
        recent.markPendingRetry("BANK_UNAVAILABLE", BASE.plus(1, ChronoUnit.DAYS));
        repository.insert(recent);

        var stuck = repository.findStuck(PaymentStatus.PENDING_RETRY, BASE.plus(1, ChronoUnit.HOURS), 2);

        assertThat(stuck).extracting(Payment::id)
                .containsExactly("pay_old0_" + run, "pay_old1_" + run);
        assertThat(repository.findStuck(PaymentStatus.SETTLED, BASE.plus(1, ChronoUnit.HOURS), 10)
                .stream().map(Payment::id)).noneMatch(id -> id.endsWith(run));
    }
}
