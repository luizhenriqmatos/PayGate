package com.paygate.domain.model;

/**
 * Lifecycle of a payment.
 *
 * <pre>
 * PROCESSING ──► AUTHORIZED ──► SETTLED
 *     │  ▲
 *     │  └── PENDING_RETRY (bank unavailable / circuit open; recovered later)
 *     └────► REJECTED (bank declined)
 * </pre>
 */
public enum PaymentStatus {
    PROCESSING,
    AUTHORIZED,
    SETTLED,
    PENDING_RETRY,
    REJECTED;

    public boolean isFinal() {
        return this == SETTLED || this == REJECTED;
    }
}
