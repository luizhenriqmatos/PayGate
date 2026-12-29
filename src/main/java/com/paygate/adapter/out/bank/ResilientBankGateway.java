package com.paygate.adapter.out.bank;

import com.paygate.application.port.out.BankGateway;
import com.paygate.domain.model.BankDecision;
import com.paygate.domain.model.Payment;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.function.Supplier;

/**
 * Outbound adapter guarding the bank with Resilience4j.
 *
 * <p>Order: {@code Retry( CircuitBreaker( call ) )}. Each retry attempt is recorded by the
 * breaker; once the failure rate crosses the threshold the breaker OPENS and calls fail fast
 * with {@link CallNotPermittedException} (not retried). The fallback turns both cases into
 * {@link BankDecision.Outcome#UNAVAILABLE}, which the core maps to {@code PENDING_RETRY}.
 */
@Component
public class ResilientBankGateway implements BankGateway {

    public static final String INSTANCE = "bankAdapter";

    private final SimulatedBankClient client;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;
    private final MeterRegistry meterRegistry;

    public ResilientBankGateway(SimulatedBankClient client, CircuitBreakerRegistry circuitBreakers,
                                RetryRegistry retries, MeterRegistry meterRegistry) {
        this.client = client;
        this.circuitBreaker = circuitBreakers.circuitBreaker(INSTANCE);
        this.retry = retries.retry(INSTANCE);
        this.meterRegistry = meterRegistry;
    }

    @Override
    public BankDecision authorize(Payment payment) {
        return call("authorize", () -> client.authorize(payment.id(), payment.amount(), payment.currency()));
    }

    @Override
    public BankDecision settle(Payment payment) {
        return call("settle", () -> client.settle(payment.id(), payment.authorizationCode()));
    }

    private BankDecision call(String operation, Supplier<BankDecision> bankCall) {
        Supplier<BankDecision> guarded = Retry.decorateSupplier(retry,
                CircuitBreaker.decorateSupplier(circuitBreaker, bankCall));
        Timer.Sample sample = Timer.start(meterRegistry);
        BankDecision decision;
        try {
            decision = guarded.get();
        } catch (CallNotPermittedException open) {
            decision = BankDecision.unavailable("CIRCUIT_OPEN");
        } catch (BankUnavailableException down) {
            decision = BankDecision.unavailable("BANK_UNAVAILABLE");
        }
        sample.stop(Timer.builder("paygate.bank.calls")
                .description("Calls to the bank adapter, including retries and fallback")
                .tag("operation", operation)
                .tag("outcome", decision.outcome().name().toLowerCase(Locale.ROOT))
                .publishPercentileHistogram()
                .register(meterRegistry));
        return decision;
    }

    CircuitBreaker circuitBreaker() {
        return circuitBreaker;
    }
}
