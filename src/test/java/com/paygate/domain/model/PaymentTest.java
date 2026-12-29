package com.paygate.domain.model;

import com.paygate.domain.exception.IllegalPaymentTransitionException;
import com.paygate.domain.exception.InvalidPaymentException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentTest {

    private static final Instant T0 = Instant.parse("2026-11-06T12:00:00Z");
    private static final Instant T1 = T0.plusSeconds(1);

    static Payment newPayment() {
        BigDecimal amount = new BigDecimal("249.90");
        return Payment.request("pay_123", "key-123", amount, "brl",
                Payment.fingerprint("pay_123", amount, "BRL"), "trace-1", T0);
    }

    @Nested
    @DisplayName("creation")
    class Creation {

        @Test
        void startsProcessingWithNormalizedValues() {
            Payment payment = Payment.request("pay_123", "key-123", new BigDecimal("10"), " usd ", "fp", "t", T0);

            assertThat(payment.status()).isEqualTo(PaymentStatus.PROCESSING);
            assertThat(payment.amount()).isEqualByComparingTo("10.00").hasToString("10.00");
            assertThat(payment.currency()).isEqualTo("USD");
            assertThat(payment.createdAt()).isEqualTo(T0);
            assertThat(payment.updatedAt()).isEqualTo(T0);
            assertThat(payment.version()).isNull();
            assertThat(payment.isAwaitingAuthorization()).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-1", "0.001", "1000000000000000.00"})
        void rejectsInvalidAmounts(String amount) {
            assertThatThrownBy(() -> Payment.request("pay_123", "key", new BigDecimal(amount), "BRL", "fp", "t", T0))
                    .isInstanceOf(InvalidPaymentException.class);
        }

        @Test
        void rejectsNullAmount() {
            assertThatThrownBy(() -> Payment.request("pay_123", "key", null, "BRL", "fp", "t", T0))
                    .isInstanceOf(InvalidPaymentException.class)
                    .hasMessageContaining("greater than zero");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"XXX1", "ZZZ", "  "})
        void rejectsInvalidCurrencies(String currency) {
            assertThatThrownBy(() -> Payment.request("pay_123", "key", BigDecimal.ONE, currency, "fp", "t", T0))
                    .isInstanceOf(InvalidPaymentException.class);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"ab", "has space", "way-too-long-identifier-way-too-long-identifier-way-too-long-identifier"})
        void rejectsInvalidPaymentIds(String id) {
            assertThatThrownBy(() -> Payment.request(id, "key", BigDecimal.ONE, "BRL", "fp", "t", T0))
                    .isInstanceOf(InvalidPaymentException.class)
                    .hasMessageContaining("paymentId");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"has space", "ação"})
        void rejectsInvalidIdempotencyKeys(String key) {
            assertThatThrownBy(() -> Payment.request("pay_123", key, BigDecimal.ONE, "BRL", "fp", "t", T0))
                    .isInstanceOf(InvalidPaymentException.class)
                    .hasMessageContaining("Idempotency-Key");
        }
    }

    @Nested
    @DisplayName("fingerprint")
    class Fingerprint {

        @Test
        void isStableAcrossEquivalentRepresentations() {
            assertThat(Payment.fingerprint("pay_1", new BigDecimal("10"), "brl"))
                    .isEqualTo(Payment.fingerprint("pay_1", new BigDecimal("10.00"), "BRL"))
                    .hasSize(64);
        }

        @Test
        void changesWhenAnyFieldChanges() {
            String base = Payment.fingerprint("pay_1", BigDecimal.TEN, "BRL");
            assertThat(Payment.fingerprint("pay_2", BigDecimal.TEN, "BRL")).isNotEqualTo(base);
            assertThat(Payment.fingerprint("pay_1", BigDecimal.ONE, "BRL")).isNotEqualTo(base);
            assertThat(Payment.fingerprint("pay_1", BigDecimal.TEN, "USD")).isNotEqualTo(base);
            assertThat(Payment.fingerprint(null, BigDecimal.TEN, "BRL")).isNotEqualTo(base);
        }

        @Test
        void matchesRequest() {
            Payment payment = newPayment();
            assertThat(payment.matchesRequest(Payment.fingerprint("pay_123", new BigDecimal("249.9"), "BRL"))).isTrue();
            assertThat(payment.matchesRequest("other")).isFalse();
        }
    }

    @Nested
    @DisplayName("lifecycle")
    class Lifecycle {

        @Test
        void happyPathAuthorizeThenSettle() {
            Payment payment = newPayment();

            payment.authorize("AUTH-1", T1);
            assertThat(payment.status()).isEqualTo(PaymentStatus.AUTHORIZED);
            assertThat(payment.authorizationCode()).isEqualTo("AUTH-1");
            assertThat(payment.isAwaitingSettlement()).isTrue();

            payment.deferSettlement("BANK_UNAVAILABLE", T1);
            assertThat(payment.status()).isEqualTo(PaymentStatus.AUTHORIZED);
            assertThat(payment.failureReason()).isEqualTo("BANK_UNAVAILABLE");

            payment.settle(T1.plusSeconds(1));
            assertThat(payment.status()).isEqualTo(PaymentStatus.SETTLED);
            assertThat(payment.status().isFinal()).isTrue();
            assertThat(payment.failureReason()).isNull();
            assertThat(payment.updatedAt()).isEqualTo(T1.plusSeconds(1));
        }

        @Test
        void rejectIsFinal() {
            Payment payment = newPayment();
            payment.reject("LIMIT_EXCEEDED", T1);

            assertThat(payment.status()).isEqualTo(PaymentStatus.REJECTED);
            assertThat(payment.status().isFinal()).isTrue();
            assertThat(payment.failureReason()).isEqualTo("LIMIT_EXCEEDED");
            assertThatThrownBy(() -> payment.authorize("x", T1)).isInstanceOf(IllegalPaymentTransitionException.class);
            assertThatThrownBy(() -> payment.settle(T1)).isInstanceOf(IllegalPaymentTransitionException.class);
        }

        @Test
        void pendingRetryCanBeRequeued() {
            Payment payment = newPayment();
            payment.markPendingRetry("CIRCUIT_OPEN", T1);
            assertThat(payment.status()).isEqualTo(PaymentStatus.PENDING_RETRY);
            assertThat(payment.status().isFinal()).isFalse();

            payment.requeue(T1.plusSeconds(5));
            assertThat(payment.status()).isEqualTo(PaymentStatus.PROCESSING);
            assertThat(payment.updatedAt()).isEqualTo(T1.plusSeconds(5));

            payment.authorize("AUTH-2", T1.plusSeconds(6));
            assertThat(payment.failureReason()).isNull();
        }

        @Test
        void invalidTransitionsAreRefused() {
            Payment payment = newPayment();
            assertThatThrownBy(() -> payment.settle(T1))
                    .isInstanceOf(IllegalPaymentTransitionException.class)
                    .hasMessageContaining("cannot settle while PROCESSING");
            assertThatThrownBy(() -> payment.requeue(T1)).isInstanceOf(IllegalPaymentTransitionException.class);
            assertThatThrownBy(() -> payment.deferSettlement("x", T1)).isInstanceOf(IllegalPaymentTransitionException.class);

            payment.authorize("AUTH", T1);
            assertThatThrownBy(() -> payment.reject("x", T1)).isInstanceOf(IllegalPaymentTransitionException.class);
            assertThatThrownBy(() -> payment.markPendingRetry("x", T1)).isInstanceOf(IllegalPaymentTransitionException.class);
        }

        @Test
        void touchOnlyMovesTheClock() {
            Payment payment = newPayment();
            payment.touch(T1);
            assertThat(payment.updatedAt()).isEqualTo(T1);
            assertThat(payment.status()).isEqualTo(PaymentStatus.PROCESSING);
        }

        @Test
        void restoreKeepsEveryField() {
            Payment restored = Payment.restore("pay_1", "k", BigDecimal.TEN, "BRL", "fp", "trace", PaymentStatus.AUTHORIZED,
                    "AUTH", "reason", T0, T1, 3L);

            assertThat(restored.id()).isEqualTo("pay_1");
            assertThat(restored.idempotencyKey()).isEqualTo("k");
            assertThat(restored.requestFingerprint()).isEqualTo("fp");
            assertThat(restored.traceId()).isEqualTo("trace");
            assertThat(restored.authorizationCode()).isEqualTo("AUTH");
            assertThat(restored.failureReason()).isEqualTo("reason");
            assertThat(restored.createdAt()).isEqualTo(T0);
            assertThat(restored.version()).isEqualTo(3L);
        }
    }

    @Test
    void eventCarriesPaymentSnapshot() {
        Payment payment = newPayment();
        PaymentEvent event = PaymentEvent.of("evt-1", PaymentEventType.PAYMENT_REQUESTED, payment, T1);

        assertThat(event.paymentId()).isEqualTo("pay_123");
        assertThat(event.idempotencyKey()).isEqualTo("key-123");
        assertThat(event.amount()).isEqualByComparingTo("249.90");
        assertThat(event.status()).isEqualTo(PaymentStatus.PROCESSING);
        assertThat(event.traceId()).isEqualTo("trace-1");
        assertThat(event.type().eventName()).isEqualTo("PaymentRequested");
        assertThatThrownBy(() -> new PaymentEvent(null, PaymentEventType.PAYMENT_SETTLED, "p", null, null, null, null, null, T1))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void bankDecisionFactories() {
        assertThat(BankDecision.approved("A").outcome()).isEqualTo(BankDecision.Outcome.APPROVED);
        assertThat(BankDecision.declined("D").reason()).isEqualTo("D");
        assertThat(BankDecision.unavailable("U").outcome()).isEqualTo(BankDecision.Outcome.UNAVAILABLE);
        assertThatThrownBy(() -> new BankDecision(null, null, null)).isInstanceOf(NullPointerException.class);
    }
}
