package com.paygate.adapter.out.bank;

import com.paygate.domain.model.BankDecision;
import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentStatus;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Uses the real Resilience4j state machine (not mocked) with short timings. */
class ResilientBankGatewayTest {

    private final SimulatedBankClient client = mock(SimulatedBankClient.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private ResilientBankGateway gateway;

    private final Payment payment = Payment.restore("pay_1", "k", new BigDecimal("10.00"), "BRL", "fp", "t",
            PaymentStatus.PROCESSING, null, null, Instant.now(), Instant.now(), 0L);

    @BeforeEach
    void setUp() {
        CircuitBreakerConfig breaker = CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMillis(300))
                .permittedNumberOfCallsInHalfOpenState(1)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .recordExceptions(BankUnavailableException.class)
                .build();
        RetryConfig retry = RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(1))
                .retryExceptions(BankUnavailableException.class)
                .ignoreExceptions(CallNotPermittedException.class)
                .build();
        gateway = new ResilientBankGateway(client, CircuitBreakerRegistry.of(breaker), RetryRegistry.of(retry), meters);
    }

    @Test
    void approvedCallPassesThrough() {
        when(client.authorize("pay_1", payment.amount(), "BRL")).thenReturn(BankDecision.approved("AUTH-1"));

        BankDecision decision = gateway.authorize(payment);

        assertThat(decision).isEqualTo(BankDecision.approved("AUTH-1"));
        assertThat(meters.get("paygate.bank.calls").tag("operation", "authorize").tag("outcome", "approved")
                .timer().count()).isEqualTo(1);
    }

    @Test
    void declineIsABusinessAnswerAndIsNotRetried() {
        when(client.authorize(any(), any(), any())).thenReturn(BankDecision.declined("LIMIT_EXCEEDED"));

        assertThat(gateway.authorize(payment).outcome()).isEqualTo(BankDecision.Outcome.DECLINED);
        verify(client, times(1)).authorize(any(), any(), any());
        assertThat(gateway.circuitBreaker().getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void transientFailureIsRetried() {
        when(client.authorize(any(), any(), any()))
                .thenThrow(new BankUnavailableException("blip"))
                .thenReturn(BankDecision.approved("AUTH-2"));

        assertThat(gateway.authorize(payment).reference()).isEqualTo("AUTH-2");
        verify(client, times(2)).authorize(any(), any(), any());
    }

    @Test
    void persistentFailureFallsBackToUnavailable() {
        when(client.settle(any(), any())).thenThrow(new BankUnavailableException("down"));

        BankDecision decision = gateway.settle(payment);

        assertThat(decision).isEqualTo(BankDecision.unavailable("BANK_UNAVAILABLE"));
        verify(client, times(2)).settle(any(), any());
    }

    @Test
    void breakerOpensFailsFastThenRecoversThroughHalfOpen() {
        when(client.authorize(any(), any(), any())).thenThrow(new BankUnavailableException("down"));

        gateway.authorize(payment); // 2 failed attempts
        gateway.authorize(payment); // 2 more -> 4/4 failures -> OPEN
        assertThat(gateway.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        BankDecision whileOpen = gateway.authorize(payment);
        assertThat(whileOpen).isEqualTo(BankDecision.unavailable("CIRCUIT_OPEN"));
        verify(client, times(4)).authorize(any(), any(), any()); // the open breaker did not call the bank

        await().atMost(Duration.ofSeconds(2))
                .until(() -> gateway.circuitBreaker().getState() == CircuitBreaker.State.HALF_OPEN);

        doReturn(BankDecision.approved("AUTH-3")).when(client).authorize(any(), any(), any());
        assertThat(gateway.authorize(payment).outcome()).isEqualTo(BankDecision.Outcome.APPROVED);
        assertThat(gateway.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
