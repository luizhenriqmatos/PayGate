package com.paygate.adapter.out.bank;

import com.paygate.domain.model.BankDecision;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimulatedBankClientTest {

    private final BankSimulationProperties properties =
            new BankSimulationProperties(new BigDecimal("100.00"), BankSimulation.Mode.HEALTHY, Duration.ZERO);
    private final BankSimulation simulation = new BankSimulation(properties);
    private final SimulatedBankClient client = new SimulatedBankClient(simulation, properties);

    @Test
    void approvesUpToTheLimit() {
        BankDecision decision = client.authorize("pay_1", new BigDecimal("100.00"), "BRL");

        assertThat(decision.outcome()).isEqualTo(BankDecision.Outcome.APPROVED);
        assertThat(decision.reference()).matches("AUTH-\\d{6}");
    }

    @Test
    void declinesAboveTheLimit() {
        assertThat(client.authorize("pay_1", new BigDecimal("100.01"), "BRL"))
                .isEqualTo(BankDecision.declined("LIMIT_EXCEEDED"));
    }

    @Test
    void settlementEchoesAuthorizationCode() {
        assertThat(client.settle("pay_1", "AUTH-1")).isEqualTo(BankDecision.approved("AUTH-1"));
    }

    @Test
    void downModeThrowsTechnicalFailure() {
        simulation.update(BankSimulation.Mode.DOWN, null);

        assertThatThrownBy(() -> client.authorize("pay_1", BigDecimal.ONE, "BRL"))
                .isInstanceOf(BankUnavailableException.class);
        assertThatThrownBy(() -> client.settle("pay_1", "AUTH")).isInstanceOf(BankUnavailableException.class);
    }

    @Test
    void latencyIsApplied() {
        simulation.update(null, Duration.ofMillis(50));
        long start = System.nanoTime();

        client.settle("pay_1", "AUTH");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(45));
        assertThat(simulation.current().mode()).isEqualTo(BankSimulation.Mode.HEALTHY);
    }

    @Test
    void interruptedCallIsReportedAsUnavailable() {
        simulation.update(null, Duration.ofSeconds(5));
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> client.settle("pay_1", "AUTH")).isInstanceOf(BankUnavailableException.class);
        } finally {
            Thread.interrupted(); // clear flag for the next tests
        }
    }
}
