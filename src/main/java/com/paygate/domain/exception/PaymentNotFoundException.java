package com.paygate.domain.exception;

public class PaymentNotFoundException extends RuntimeException {

    public PaymentNotFoundException(String paymentId) {
        super("Payment %s not found".formatted(paymentId));
    }
}
