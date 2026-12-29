package com.paygate.application.port.in;

import com.paygate.domain.model.PaymentEvent;

/** Driven by the Kafka listeners. Both operations are idempotent per {@code eventId}. */
public interface ProcessPaymentEventUseCase {

    /** Handles PaymentRequested: asks the bank to authorize. */
    void authorize(PaymentEvent requested);

    /** Handles PaymentAuthorized: asks the bank to settle. */
    void settle(PaymentEvent authorized);
}
