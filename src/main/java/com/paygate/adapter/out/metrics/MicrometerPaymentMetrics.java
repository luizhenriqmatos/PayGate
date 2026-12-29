package com.paygate.adapter.out.metrics;

import com.paygate.application.port.out.PaymentMetrics;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Prometheus names (Micrometer converts dots to underscores and adds {@code _total}):
 * <ul>
 *   <li>{@code paygate_payment_events_total{type, direction=published|consumed|duplicate|failed}}</li>
 *   <li>{@code paygate_payments_status_total{status}}</li>
 *   <li>{@code paygate_idempotency_replays_total}</li>
 *   <li>{@code paygate_payments_recovered_total}</li>
 * </ul>
 */
@Component
class MicrometerPaymentMetrics implements PaymentMetrics {

    private final MeterRegistry registry;

    MicrometerPaymentMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void statusReached(PaymentStatus status) {
        Counter.builder("paygate.payments.status")
                .description("Payments that reached a status")
                .tag("status", status.name())
                .register(registry)
                .increment();
    }

    @Override
    public void eventPublished(PaymentEventType type) {
        event(type, "published");
    }

    @Override
    public void eventPublicationFailed(PaymentEventType type) {
        event(type, "failed");
    }

    @Override
    public void eventConsumed(PaymentEventType type) {
        event(type, "consumed");
    }

    @Override
    public void duplicateEventIgnored(PaymentEventType type) {
        event(type, "duplicate");
    }

    @Override
    public void idempotentReplay() {
        Counter.builder("paygate.idempotency.replays")
                .description("Requests answered from an existing Idempotency-Key")
                .register(registry)
                .increment();
    }

    @Override
    public void paymentsRecovered(int count) {
        Counter.builder("paygate.payments.recovered")
                .description("Stuck payments re-emitted by the recovery job")
                .register(registry)
                .increment(count);
    }

    private void event(PaymentEventType type, String direction) {
        Counter.builder("paygate.payment.events")
                .description("Payment events by type and direction")
                .tag("type", type.eventName())
                .tag("direction", direction)
                .register(registry)
                .increment();
    }
}
