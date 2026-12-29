package com.paygate.adapter.out.bank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * @param approvalLimit amounts above this are declined with {@code LIMIT_EXCEEDED}
 * @param mode          initial mode of the simulated bank
 * @param latency       artificial delay per call (useful to trigger slow-call detection)
 */
@ConfigurationProperties("paygate.bank")
public record BankSimulationProperties(
        @DefaultValue("10000.00") BigDecimal approvalLimit,
        @DefaultValue("HEALTHY") BankSimulation.Mode mode,
        @DefaultValue("0ms") Duration latency) {
}
