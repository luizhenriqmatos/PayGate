package com.paygate.application.port.in;

/**
 * Finds payments stuck in a non-final state for too long (bank was down, event publish
 * failed, settlement deferred) and re-emits the event that moves them forward.
 */
public interface RecoverPaymentsUseCase {

    /** @return how many payments were re-emitted */
    int recoverStuckPayments();
}
