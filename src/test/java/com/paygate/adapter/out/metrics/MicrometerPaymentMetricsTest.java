package com.paygate.adapter.out.metrics;

import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerPaymentMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerPaymentMetrics metrics = new MicrometerPaymentMetrics(registry);

    @Test
    void countsEventsByTypeAndDirection() {
        metrics.eventPublished(PaymentEventType.PAYMENT_REQUESTED);
        metrics.eventPublished(PaymentEventType.PAYMENT_REQUESTED);
        metrics.eventConsumed(PaymentEventType.PAYMENT_REQUESTED);
        metrics.duplicateEventIgnored(PaymentEventType.PAYMENT_AUTHORIZED);
        metrics.eventPublicationFailed(PaymentEventType.PAYMENT_SETTLED);

        assertThat(count("PaymentRequested", "published")).isEqualTo(2);
        assertThat(count("PaymentRequested", "consumed")).isEqualTo(1);
        assertThat(count("PaymentAuthorized", "duplicate")).isEqualTo(1);
        assertThat(count("PaymentSettled", "failed")).isEqualTo(1);
    }

    @Test
    void countsStatusesReplaysAndRecoveries() {
        metrics.statusReached(PaymentStatus.SETTLED);
        metrics.idempotentReplay();
        metrics.paymentsRecovered(3);

        assertThat(registry.get("paygate.payments.status").tag("status", "SETTLED").counter().count()).isEqualTo(1);
        assertThat(registry.get("paygate.idempotency.replays").counter().count()).isEqualTo(1);
        assertThat(registry.get("paygate.payments.recovered").counter().count()).isEqualTo(3);
    }

    private double count(String type, String direction) {
        return registry.get("paygate.payment.events").tag("type", type).tag("direction", direction).counter().count();
    }
}
