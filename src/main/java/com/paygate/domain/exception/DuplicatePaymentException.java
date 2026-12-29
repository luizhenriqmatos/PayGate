package com.paygate.domain.exception;

/** Raised by the persistence port when a payment id or idempotency key already exists. */
public class DuplicatePaymentException extends RuntimeException {

    public DuplicatePaymentException(String message, Throwable cause) {
        super(message, cause);
    }
}
