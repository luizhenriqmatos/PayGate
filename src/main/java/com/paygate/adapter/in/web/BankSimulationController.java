package com.paygate.adapter.in.web;

import com.paygate.adapter.out.bank.BankSimulation;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Demo/test control of the simulated bank. Disable with {@code paygate.simulation.enabled=false}
 * in any environment that talks to a real bank.
 */
@RestController
@RequestMapping("/api/v1/simulation/bank")
@ConditionalOnProperty(prefix = "paygate.simulation", name = "enabled", havingValue = "true", matchIfMissing = true)
class BankSimulationController {

    private final BankSimulation simulation;
    private final CircuitBreakerRegistry circuitBreakers;

    BankSimulationController(BankSimulation simulation, CircuitBreakerRegistry circuitBreakers) {
        this.simulation = simulation;
        this.circuitBreakers = circuitBreakers;
    }

    @GetMapping
    SimulationView get() {
        return view(simulation.current());
    }

    @PutMapping
    SimulationView update(@RequestBody SimulationUpdate update) {
        Duration latency = update.latencyMs() == null ? null : Duration.ofMillis(Math.max(0, update.latencyMs()));
        return view(simulation.update(update.mode(), latency));
    }

    private SimulationView view(BankSimulation.State state) {
        String breaker = circuitBreakers.circuitBreaker("bankAdapter").getState().name();
        return new SimulationView(state.mode(), state.latency().toMillis(), breaker);
    }

    record SimulationUpdate(BankSimulation.Mode mode, Long latencyMs) {
    }

    record SimulationView(BankSimulation.Mode mode, long latencyMs, String circuitBreakerState) {
    }
}
