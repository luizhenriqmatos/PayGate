package com.paygate.application.port.in;

import com.paygate.domain.model.Payment;

public interface GetPaymentUseCase {

    /** @throws com.paygate.domain.exception.PaymentNotFoundException when unknown */
    Payment get(String paymentId);
}
