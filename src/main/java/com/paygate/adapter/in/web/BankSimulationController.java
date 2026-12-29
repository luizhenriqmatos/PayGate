package com.paygate.adapter.in.web;

import com.paygate.adapter.out.bank.BankSimulation;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Demo/test control of the simulated bank. Disabled unless explicitly enabled
 * in an isolated local simulation environment.
 */
@RestController
@RequestMapping("/api/v1/simulation/bank")
@ConditionalOnProperty(prefix = "paygate.simulation", name = "enabled", havingValue = "true")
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
    SimulationView update(@Valid @RequestBody SimulationUpdate update) {
        Duration latency = update.latencyMs() == null ? null : Duration.ofMillis(update.latencyMs());
        return view(simulation.update(update.mode(), latency));
    }

    private SimulationView view(BankSimulation.State state) {
        String breaker = circuitBreakers.circuitBreaker("bankAdapter").getState().name();
        return new SimulationView(state.mode(), state.latency().toMillis(), breaker);
    }

    record SimulationUpdate(BankSimulation.Mode mode,
                            @Min(0) @Max(BankSimulation.MAX_LATENCY_MS) Long latencyMs) {
    }

    record SimulationView(BankSimulation.Mode mode, long latencyMs, String circuitBreakerState) {
    }
}
