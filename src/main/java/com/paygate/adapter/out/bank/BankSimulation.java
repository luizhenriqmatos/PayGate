package com.paygate.adapter.out.bank;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runtime switch for the simulated bank, so a demo or a test can take the bank "down"
 * and watch the circuit breaker open, the fallback park payments and the recovery job
 * finish them once the bank is back.
 */
@Component
public class BankSimulation {

    public enum Mode { HEALTHY, DOWN }

    public static final long MAX_LATENCY_MS = 5_000L;
    private static final Duration MAX_LATENCY = Duration.ofMillis(MAX_LATENCY_MS);

    public record State(Mode mode, Duration latency) {
    }

    private final AtomicReference<State> state;

    public BankSimulation(BankSimulationProperties properties) {
        validateLatency(properties.latency());
        this.state = new AtomicReference<>(new State(properties.mode(), properties.latency()));
    }

    public State current() {
        return state.get();
    }

    public State update(Mode mode, Duration latency) {
        if (latency != null) validateLatency(latency);
        // Partial updates must merge against the same atomic snapshot. A simultaneous
        // mode change must not overwrite an independent latency change (or vice versa).
        return state.updateAndGet(previous -> new State(
                mode == null ? previous.mode() : mode,
                latency == null ? previous.latency() : latency));
    }

    private static void validateLatency(Duration latency) {
        if (latency == null || latency.isNegative() || latency.compareTo(MAX_LATENCY) > 0) {
            throw new IllegalArgumentException("Simulated latency must be between 0 and 5000 ms");
        }
    }
}
