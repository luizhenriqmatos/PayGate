package com.paygate.adapter.out.bank;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BankSimulationTest {
    private BankSimulation newSimulation(Duration duration) {
        return new BankSimulation(new BankSimulationProperties(
                BigDecimal.TEN, BankSimulation.Mode.HEALTHY, duration));
    }

    @Test
    void boundsInitialAndUpdatedArtificialLatency() {
        assertThatThrownBy(() -> newSimulation(Duration.ofMillis(5001)))
                .isInstanceOf(IllegalArgumentException.class);
        BankSimulation simulation = newSimulation(Duration.ZERO);
        assertThatThrownBy(() -> simulation.update(BankSimulation.Mode.DOWN, Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> simulation.update(BankSimulation.Mode.DOWN, Duration.ofMillis(5001)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(simulation.current()).isEqualTo(new BankSimulation.State(BankSimulation.Mode.HEALTHY, Duration.ZERO));
        assertThat(simulation.update(null, Duration.ofSeconds(5)).latency()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void independentConcurrentPartialUpdatesDoNotOverwriteEachOther() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 100; i++) {
                BankSimulation simulation = newSimulation(Duration.ZERO);
                var start = new CyclicBarrier(2);
                var mode = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return simulation.update(BankSimulation.Mode.DOWN, null);
                });
                var latency = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return simulation.update(null, Duration.ofMillis(20));
                });
                mode.get(5, TimeUnit.SECONDS);
                latency.get(5, TimeUnit.SECONDS);
                assertThat(simulation.current()).isEqualTo(new BankSimulation.State(BankSimulation.Mode.DOWN, Duration.ofMillis(20)));
            }
        }
    }
}
