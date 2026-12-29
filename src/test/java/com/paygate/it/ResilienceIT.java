package com.paygate.it;

import com.paygate.application.port.in.RecoverPaymentsUseCase;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@DisplayName("IT-10..11 · Resilience4j circuit breaker, fallback and recovery")
class ResilienceIT extends AbstractIntegrationTest {

    @Autowired RecoverPaymentsUseCase recovery;

    @Test
    @DisplayName("IT-10 · bank outage: CLOSED -> OPEN, payments parked as PENDING_RETRY, then HALF_OPEN -> CLOSED and all settle")
    void outageIsContainedAndRecovered() {
        List<StateTransition> transitions = new CopyOnWriteArrayList<>();
        breaker().getEventPublisher().onStateTransition(e -> transitions.add(e.getStateTransition()));
        setBankMode("DOWN");

        List<String> ids = List.of("10.00", "20.00", "30.00").stream()
                .map(amount -> (String) createPayment(uniqueKey("outage"), amount).getBody().get("paymentId"))
                .toList();

        // Fallback: no exception reaches the consumer, payments are parked instead of lost.
        ids.forEach(id -> awaitStatus(id, "PENDING_RETRY"));
        assertThat(transitions).startsWith(StateTransition.CLOSED_TO_OPEN);
        assertThat(ids).extracting(id -> getPayment(id).getBody().get("failureReason"))
                .contains("CIRCUIT_OPEN")
                .allMatch(reason -> "BANK_UNAVAILABLE".equals(reason) || "CIRCUIT_OPEN".equals(reason));
        assertThat(simulationView().get("circuitBreakerState")).isIn("OPEN", "HALF_OPEN");

        // Bank comes back; after the open-state wait the breaker lets probe calls through.
        setBankMode("HEALTHY");
        await().atMost(TIMEOUT).until(() -> breaker().getState() == CircuitBreaker.State.HALF_OPEN);

        assertThat(recovery.recoverStuckPayments()).isGreaterThanOrEqualTo(ids.size());
        ids.forEach(id -> awaitStatus(id, "SETTLED"));
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(transitions).containsSubsequence(StateTransition.CLOSED_TO_OPEN,
                StateTransition.OPEN_TO_HALF_OPEN, StateTransition.HALF_OPEN_TO_CLOSED);
    }

    @Test
    @DisplayName("IT-11 · health endpoint reports the breaker state without failing readiness")
    void healthReportsCircuitBreaker() {
        breaker().transitionToOpenState();

        Map<?, ?> health = http.getForObject("/actuator/health", Map.class);

        assertThat(health.get("status")).isEqualTo("UP");
        Map<?, ?> components = (Map<?, ?>) health.get("components");
        Map<?, ?> breakers = (Map<?, ?>) components.get("circuitBreakers");
        Map<?, ?> bank = (Map<?, ?>) ((Map<?, ?>) breakers.get("details")).get("bankAdapter");
        assertThat(((Map<?, ?>) bank.get("details")).get("state")).isEqualTo("OPEN");
        assertThat(((Map<?, ?>) components.get("db")).get("status")).isEqualTo("UP");
    }

    private void setBankMode(String mode) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        http.exchange("/api/v1/simulation/bank", HttpMethod.PUT,
                new HttpEntity<>("{\"mode\":\"%s\"}".formatted(mode), headers), Map.class);
        assertThat(simulationView()).containsEntry("mode", mode);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> simulationView() {
        return http.getForObject("/api/v1/simulation/bank", Map.class);
    }
}
