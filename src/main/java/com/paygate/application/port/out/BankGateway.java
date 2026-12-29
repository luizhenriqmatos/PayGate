package com.paygate.application.port.out;

import com.paygate.domain.model.BankDecision;
import com.paygate.domain.model.Payment;

/**
 * External bank. Implementations must never throw for technical failures: they return
 * {@link BankDecision.Outcome#UNAVAILABLE} instead (that is the fallback contract).
 */
public interface BankGateway {

    BankDecision authorize(Payment payment);

    BankDecision settle(Payment payment);
}
