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

    public record State(Mode mode, Duration latency) {
    }

    private final AtomicReference<State> state;

    public BankSimulation(BankSimulationProperties properties) {
        this.state = new AtomicReference<>(new State(properties.mode(), properties.latency()));
    }

    public State current() {
        return state.get();
    }

    public State update(Mode mode, Duration latency) {
        State next = new State(mode == null ? current().mode() : mode,
                latency == null ? current().latency() : latency);
        state.set(next);
        return next;
    }
}
