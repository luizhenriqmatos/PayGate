package com.paygate.application.service;

import com.paygate.application.port.in.CreatePaymentUseCase.CreatePaymentCommand;
import com.paygate.application.port.in.CreatePaymentUseCase.CreatePaymentResult;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-06T12:00:00Z");
    private static final BigDecimal AMOUNT = new BigDecimal("249.90");

    @Mock PaymentRepository repository;
    @Mock PaymentEventPublisher publisher;
    @Mock BankGateway bank;
    @Mock PaymentMetrics metrics;

    PaymentService service;

    @BeforeEach
    void setUp() {
        IdGenerator ids = new IdGenerator() {
            private int events;

            @Override
            public String newPaymentId() {
                return "pay_generated";
            }

            @Override
            public String newEventId() {
                return "evt-" + (++events);
            }
        };
        service = new PaymentService(repository, publisher, bank, metrics, Clock.fixed(NOW, ZoneOffset.UTC), ids,
                new RecoveryPolicy(Duration.ofSeconds(30), 50), (write, event) -> write.get());
    }

    private static CreatePaymentCommand command(String paymentId, BigDecimal amount) {
        return new CreatePaymentCommand("key-1", paymentId, amount, "BRL", "trace-1");
    }

    private static Payment processing(String id) {
        return Payment.restore(id, "key-1", AMOUNT, "BRL", Payment.fingerprint(id, AMOUNT, "BRL"), "trace-1",
                PaymentStatus.PROCESSING, null, null, NOW, NOW, 0L);
    }

    private static Payment withStatus(String id, PaymentStatus status) {
        return Payment.restore(id, "key-1", AMOUNT, "BRL", "fp", "trace-1", status,
                status == PaymentStatus.AUTHORIZED ? "AUTH-1" : null, null, NOW, NOW, 1L);
    }

    private static PaymentEvent event(String eventId, PaymentEventType type, String paymentId) {
        return new PaymentEvent(eventId, type, paymentId, "key-1", AMOUNT, "BRL", null, "trace-1", NOW);
    }

    @Nested
    @DisplayName("create")
    class Create {

        @Test
        void persistsAndPublishesPaymentRequested() {
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
            when(repository.findById("pay_1")).thenReturn(Optional.empty());
            when(repository.insert(any())).thenAnswer(inv -> inv.getArgument(0));
            when(publisher.publish(any())).thenReturn(42L);

            CreatePaymentResult result = service.create(command("pay_1", AMOUNT));

            assertThat(result.replayed()).isFalse();
            assertThat(result.kafkaOffset()).isEqualTo(42L);
            assertThat(result.payment().status()).isEqualTo(PaymentStatus.PROCESSING);
            assertThat(result.payment().traceId()).isEqualTo("trace-1");

            ArgumentCaptor<PaymentEvent> published = ArgumentCaptor.forClass(PaymentEvent.class);
            verify(publisher).publish(published.capture());
            assertThat(published.getValue().type()).isEqualTo(PaymentEventType.PAYMENT_REQUESTED);
            assertThat(published.getValue().eventId()).isEqualTo("evt-1");
            assertThat(published.getValue().traceId()).isEqualTo("trace-1");
            verify(metrics).statusReached(PaymentStatus.PROCESSING);
            verify(metrics).eventPublished(PaymentEventType.PAYMENT_REQUESTED);
        }

        @Test
        void generatesPaymentIdWhenAbsent() {
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
            when(repository.findById("pay_generated")).thenReturn(Optional.empty());
            when(repository.insert(any())).thenAnswer(inv -> inv.getArgument(0));

            CreatePaymentResult result = service.create(command(null, AMOUNT));

            assertThat(result.payment().id()).isEqualTo("pay_generated");
        }

        @Test
        void replaysKnownIdempotencyKeyWithoutSideEffects() {
            Payment existing = processing("pay_1");
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(existing));

            CreatePaymentResult result = service.create(command("pay_1", new BigDecimal("249.9")));

            assertThat(result.replayed()).isTrue();
            assertThat(result.payment()).isSameAs(existing);
            assertThat(result.kafkaOffset()).isNull();
            verify(repository, never()).insert(any());
            verifyNoInteractions(publisher);
            verify(metrics).idempotentReplay();
        }

        @Test
        void refusesKeyReuseWithDifferentBody() {
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(processing("pay_1")));

            assertThatThrownBy(() -> service.create(command("pay_1", new BigDecimal("1.00"))))
                    .isInstanceOf(IdempotencyConflictException.class)
                    .hasMessageContaining("key-1");
            verify(repository, never()).insert(any());
        }

        @Test
        void refusesPaymentIdOwnedByAnotherKey() {
            Payment ownedByOtherKey = Payment.restore("pay_1", "other-key", AMOUNT, "BRL", "fp", "t",
                    PaymentStatus.PROCESSING, null, null, NOW, NOW, 0L);
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
            when(repository.findById("pay_1")).thenReturn(Optional.of(ownedByOtherKey));

            assertThatThrownBy(() -> service.create(command("pay_1", AMOUNT)))
                    .isInstanceOf(IdempotencyConflictException.class)
                    .hasMessageContaining("pay_1");
        }

        @Test
        void paymentCommittedByConcurrentTwinIsReplayed() {
            Payment twin = processing("pay_1"); // same key, committed between our two lookups
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
            when(repository.findById("pay_1")).thenReturn(Optional.of(twin));

            CreatePaymentResult result = service.create(command("pay_1", AMOUNT));

            assertThat(result.replayed()).isTrue();
            assertThat(result.payment()).isSameAs(twin);
            verify(repository, never()).insert(any());
        }

        @Test
        void concurrentDuplicateBecomesReplay() {
            Payment winner = processing("pay_1");
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty(), Optional.of(winner));
            when(repository.findById("pay_1")).thenReturn(Optional.empty());
            when(repository.insert(any())).thenThrow(new DuplicatePaymentException("dup", null));

            CreatePaymentResult result = service.create(command("pay_1", AMOUNT));

            assertThat(result.replayed()).isTrue();
            assertThat(result.payment()).isSameAs(winner);
            verifyNoInteractions(publisher);
        }

        @Test
        void concurrentDuplicateWithUnknownKeyIsConflict() {
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
            when(repository.findById("pay_1")).thenReturn(Optional.empty());
            when(repository.insert(any())).thenThrow(new DuplicatePaymentException("dup", null));

            assertThatThrownBy(() -> service.create(command("pay_1", AMOUNT)))
                    .isInstanceOf(IdempotencyConflictException.class);
        }

        @Test
        void keepsProcessingWhenKafkaIsDown() {
            when(repository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
            when(repository.findById("pay_1")).thenReturn(Optional.empty());
            when(repository.insert(any())).thenAnswer(inv -> inv.getArgument(0));
            when(publisher.publish(any())).thenThrow(new EventPublicationException("down", null));

            CreatePaymentResult result = service.create(command("pay_1", AMOUNT));

            assertThat(result.replayed()).isFalse();
            assertThat(result.kafkaOffset()).isNull();
            assertThat(result.payment().status()).isEqualTo(PaymentStatus.PROCESSING);
            verify(metrics).eventPublicationFailed(PaymentEventType.PAYMENT_REQUESTED);
        }
    }

    @Nested
    @DisplayName("get")
    class Get {

        @Test
        void returnsPayment() {
            Payment payment = processing("pay_1");
            when(repository.findById("pay_1")).thenReturn(Optional.of(payment));
            assertThat(service.get("pay_1")).isSameAs(payment);
        }

        @Test
        void unknownPaymentIsNotFound() {
            when(repository.findById("nope")).thenReturn(Optional.empty());
            assertThatThrownBy(() -> service.get("nope")).isInstanceOf(PaymentNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("authorize (PaymentRequested)")
    class Authorize {

        private final PaymentEvent requested = event("evt-in", PaymentEventType.PAYMENT_REQUESTED, "pay_1");

        @Test
        void approvedPaymentIsAuthorizedAndForwarded() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(processing("pay_1")));
            when(bank.authorize(any())).thenReturn(BankDecision.approved("AUTH-9"));
            when(repository.saveAndMarkEventProcessed(any(), eq("evt-in"), eq(PaymentEventType.PAYMENT_REQUESTED)))
                    .thenAnswer(inv -> inv.getArgument(0));

            service.authorize(requested);

            ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
            verify(repository).saveAndMarkEventProcessed(saved.capture(), eq("evt-in"), eq(PaymentEventType.PAYMENT_REQUESTED));
            assertThat(saved.getValue().status()).isEqualTo(PaymentStatus.AUTHORIZED);
            assertThat(saved.getValue().authorizationCode()).isEqualTo("AUTH-9");

            ArgumentCaptor<PaymentEvent> published = ArgumentCaptor.forClass(PaymentEvent.class);
            verify(publisher).publish(published.capture());
            assertThat(published.getValue().type()).isEqualTo(PaymentEventType.PAYMENT_AUTHORIZED);
            assertThat(published.getValue().status()).isEqualTo(PaymentStatus.AUTHORIZED);
            verify(metrics).eventConsumed(PaymentEventType.PAYMENT_REQUESTED);
        }

        @Test
        void authorizedPaymentSurvivesLostForwardEvent() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(processing("pay_1")));
            when(bank.authorize(any())).thenReturn(BankDecision.approved("AUTH-9"));
            when(repository.saveAndMarkEventProcessed(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));
            when(publisher.publish(any())).thenThrow(new EventPublicationException("down", null));

            service.authorize(requested);

            verify(metrics).statusReached(PaymentStatus.AUTHORIZED);
            verify(metrics).eventPublicationFailed(PaymentEventType.PAYMENT_AUTHORIZED);
        }

        @Test
        void declinedPaymentIsRejected() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(processing("pay_1")));
            when(bank.authorize(any())).thenReturn(BankDecision.declined("LIMIT_EXCEEDED"));
            when(repository.saveAndMarkEventProcessed(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

            service.authorize(requested);

            ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
            verify(repository).saveAndMarkEventProcessed(saved.capture(), eq("evt-in"), any());
            assertThat(saved.getValue().status()).isEqualTo(PaymentStatus.REJECTED);
            assertThat(saved.getValue().failureReason()).isEqualTo("LIMIT_EXCEEDED");
            ArgumentCaptor<PaymentEvent> published = ArgumentCaptor.forClass(PaymentEvent.class);
            verify(publisher).publish(published.capture());
            assertThat(published.getValue().type()).isEqualTo(PaymentEventType.PAYMENT_REJECTED);
        }

        @Test
        void unavailableBankParksPayment() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(processing("pay_1")));
            when(bank.authorize(any())).thenReturn(BankDecision.unavailable("CIRCUIT_OPEN"));

            service.authorize(requested);

            ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
            verify(repository).saveAndMarkEventProcessed(saved.capture(), eq("evt-in"), any());
            assertThat(saved.getValue().status()).isEqualTo(PaymentStatus.PENDING_RETRY);
            assertThat(saved.getValue().failureReason()).isEqualTo("CIRCUIT_OPEN");
            verifyNoInteractions(publisher);
            verify(metrics).statusReached(PaymentStatus.PENDING_RETRY);
        }

        @Test
        void redeliveredEventIsIgnored() {
            when(repository.isEventProcessed("evt-in")).thenReturn(true);

            service.authorize(requested);

            verifyNoInteractions(bank, publisher);
            verify(repository, never()).findById(any());
            verify(metrics).duplicateEventIgnored(PaymentEventType.PAYMENT_REQUESTED);
        }

        @Test
        void eventForAlreadyAuthorizedPaymentIsIgnored() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(withStatus("pay_1", PaymentStatus.AUTHORIZED)));

            service.authorize(requested);

            verifyNoInteractions(bank, publisher);
            verify(repository).markEventProcessed("evt-in", "pay_1", PaymentEventType.PAYMENT_REQUESTED);
            verify(metrics).duplicateEventIgnored(PaymentEventType.PAYMENT_REQUESTED);
        }

        @Test
        void unknownPaymentFailsSoKafkaCanRetry() {
            when(repository.findById("pay_1")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.authorize(requested)).isInstanceOf(PaymentNotFoundException.class);
            verifyNoInteractions(bank);
        }
    }

    @Nested
    @DisplayName("settle (PaymentAuthorized)")
    class Settle {

        private final PaymentEvent authorized = event("evt-auth", PaymentEventType.PAYMENT_AUTHORIZED, "pay_1");

        @Test
        void settlesAndPublishesPaymentSettled() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(withStatus("pay_1", PaymentStatus.AUTHORIZED)));
            when(bank.settle(any())).thenReturn(BankDecision.approved("AUTH-1"));
            when(repository.saveAndMarkEventProcessed(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

            service.settle(authorized);

            ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
            verify(repository).saveAndMarkEventProcessed(saved.capture(), eq("evt-auth"), eq(PaymentEventType.PAYMENT_AUTHORIZED));
            assertThat(saved.getValue().status()).isEqualTo(PaymentStatus.SETTLED);
            ArgumentCaptor<PaymentEvent> published = ArgumentCaptor.forClass(PaymentEvent.class);
            verify(publisher).publish(published.capture());
            assertThat(published.getValue().type()).isEqualTo(PaymentEventType.PAYMENT_SETTLED);
            verify(metrics).statusReached(PaymentStatus.SETTLED);
            verify(metrics).eventConsumed(PaymentEventType.PAYMENT_AUTHORIZED);
        }

        @Test
        void settledEventLossIsTolerated() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(withStatus("pay_1", PaymentStatus.AUTHORIZED)));
            when(bank.settle(any())).thenReturn(BankDecision.approved("AUTH-1"));
            when(repository.saveAndMarkEventProcessed(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));
            when(publisher.publish(any())).thenThrow(new EventPublicationException("down", null));

            service.settle(authorized);

            verify(metrics).statusReached(PaymentStatus.SETTLED);
        }

        @Test
        void unavailableBankDefersSettlement() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(withStatus("pay_1", PaymentStatus.AUTHORIZED)));
            when(bank.settle(any())).thenReturn(BankDecision.unavailable("BANK_UNAVAILABLE"));

            service.settle(authorized);

            ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
            verify(repository).saveAndMarkEventProcessed(saved.capture(), eq("evt-auth"), any());
            assertThat(saved.getValue().status()).isEqualTo(PaymentStatus.AUTHORIZED);
            assertThat(saved.getValue().failureReason()).isEqualTo("BANK_UNAVAILABLE");
            verifyNoInteractions(publisher);
        }

        @Test
        void redeliveredEventIsIgnored() {
            when(repository.isEventProcessed("evt-auth")).thenReturn(true);

            service.settle(authorized);

            verifyNoInteractions(bank, publisher);
            verify(metrics).duplicateEventIgnored(PaymentEventType.PAYMENT_AUTHORIZED);
        }

        @Test
        void alreadySettledPaymentIsIgnored() {
            when(repository.findById("pay_1")).thenReturn(Optional.of(withStatus("pay_1", PaymentStatus.SETTLED)));

            service.settle(authorized);

            verifyNoInteractions(bank, publisher);
            verify(repository).markEventProcessed("evt-auth", "pay_1", PaymentEventType.PAYMENT_AUTHORIZED);
        }
    }

    @Nested
    @DisplayName("recoverStuckPayments")
    class Recover {

        private final Instant cutoff = NOW.minusSeconds(30);

        @Test
        void reemitsEveryStuckPayment() {
            when(repository.findStuck(PaymentStatus.PENDING_RETRY, cutoff, 50))
                    .thenReturn(List.of(withStatus("pay_pending", PaymentStatus.PENDING_RETRY)));
            when(repository.findStuck(PaymentStatus.PROCESSING, cutoff, 50))
                    .thenReturn(List.of(withStatus("pay_processing", PaymentStatus.PROCESSING)));
            when(repository.findStuck(PaymentStatus.AUTHORIZED, cutoff, 50))
                    .thenReturn(List.of(withStatus("pay_authorized", PaymentStatus.AUTHORIZED)));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            int recovered = service.recoverStuckPayments();

            assertThat(recovered).isEqualTo(3);
            ArgumentCaptor<PaymentEvent> published = ArgumentCaptor.forClass(PaymentEvent.class);
            verify(publisher, times(3)).publish(published.capture());
            assertThat(published.getAllValues())
                    .extracting(PaymentEvent::paymentId, PaymentEvent::type, PaymentEvent::status)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("pay_pending", PaymentEventType.PAYMENT_REQUESTED, PaymentStatus.PROCESSING),
                            org.assertj.core.groups.Tuple.tuple("pay_processing", PaymentEventType.PAYMENT_REQUESTED, PaymentStatus.PROCESSING),
                            org.assertj.core.groups.Tuple.tuple("pay_authorized", PaymentEventType.PAYMENT_AUTHORIZED, PaymentStatus.AUTHORIZED));
            verify(metrics).paymentsRecovered(3);
        }

        @Test
        void publishFailureIsCountedAsNotRecovered() {
            when(repository.findStuck(eq(PaymentStatus.PENDING_RETRY), any(), anyInt()))
                    .thenReturn(List.of(withStatus("pay_pending", PaymentStatus.PENDING_RETRY)));
            when(repository.findStuck(eq(PaymentStatus.PROCESSING), any(), anyInt())).thenReturn(List.of());
            when(repository.findStuck(eq(PaymentStatus.AUTHORIZED), any(), anyInt())).thenReturn(List.of());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(publisher.publish(any())).thenThrow(new EventPublicationException("down", null));

            assertThat(service.recoverStuckPayments()).isZero();
            verify(metrics, never()).paymentsRecovered(anyInt());
        }

        @Test
        void nothingStuckDoesNothing() {
            when(repository.findStuck(any(), any(), anyInt())).thenReturn(List.of());

            assertThat(service.recoverStuckPayments()).isZero();
            verifyNoInteractions(publisher);
        }
    }

    @Test
    void recoveryPolicyValidatesInput() {
        assertThatThrownBy(() -> new RecoveryPolicy(Duration.ofSeconds(-1), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RecoveryPolicy(Duration.ZERO, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void randomIdsHaveExpectedShape() {
        IdGenerator ids = IdGenerator.random();
        assertThat(ids.newPaymentId()).startsWith("pay_").hasSize(24);
        assertThat(ids.newEventId()).hasSize(36).isNotEqualTo(ids.newEventId());
    }
}
