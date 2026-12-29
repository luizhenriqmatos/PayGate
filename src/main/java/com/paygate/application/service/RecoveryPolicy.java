package com.paygate.application.service;

import java.time.Duration;
import java.util.Objects;

/**
 * @param staleAfter how long a payment may sit in a non-final state before it is re-emitted
 * @param batchSize  max payments per status handled in one recovery run
 */
public record RecoveryPolicy(Duration staleAfter, int batchSize) {

    public RecoveryPolicy {
        Objects.requireNonNull(staleAfter, "staleAfter");
        if (staleAfter.isNegative() || batchSize <= 0) {
            throw new IllegalArgumentException("staleAfter must be >= 0 and batchSize > 0");
        }
    }
}
