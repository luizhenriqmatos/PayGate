package com.paygate.adapter.in.web;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class SimulationOptInTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(BankSimulationController.class, OperationsController.class);

    @Test
    void controlsAreAbsentWithoutExplicitOptIn() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(BankSimulationController.class);
            assertThat(context).doesNotHaveBean(OperationsController.class);
        });
    }

    @Test
    void explicitFalseKeepsBothControllersAbsent() {
        runner.withPropertyValues("paygate.simulation.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(BankSimulationController.class);
            assertThat(context).doesNotHaveBean(OperationsController.class);
        });
    }
}
