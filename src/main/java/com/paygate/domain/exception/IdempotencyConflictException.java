package com.paygate.domain.exception;

/**
 * The same Idempotency-Key (or paymentId) was reused with a different request body.
 * Replaying it would hide a client bug, so the request is refused.
 */
public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException(String message) {
        super(message);
    }
}
