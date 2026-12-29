package com.paygate.application.port.out;

import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentEvent;
import java.util.function.Supplier;

/** Commit a state change and its outgoing message together. */
public interface PaymentCommit {
    Payment store(Supplier<Payment> write, PaymentEvent event);
}
