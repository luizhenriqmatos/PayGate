package com.paygate.domain.exception;

import com.paygate.domain.model.PaymentStatus;

public class IllegalPaymentTransitionException extends RuntimeException {

    public IllegalPaymentTransitionException(String paymentId, PaymentStatus from, String action) {
        super("Payment %s cannot %s while %s".formatted(paymentId, action, from));
    }
}
