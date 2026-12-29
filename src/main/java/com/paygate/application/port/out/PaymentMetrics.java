package com.paygate.application.port.out;

import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;

/** Business metrics, kept behind a port so the core does not depend on Micrometer. */
public interface PaymentMetrics {

    void statusReached(PaymentStatus status);

    void eventPublished(PaymentEventType type);

    void eventPublicationFailed(PaymentEventType type);

    void eventConsumed(PaymentEventType type);

    void duplicateEventIgnored(PaymentEventType type);

    void idempotentReplay();

    void paymentsRecovered(int count);
}
