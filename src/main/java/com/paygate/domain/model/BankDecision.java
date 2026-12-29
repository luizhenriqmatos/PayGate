package com.paygate.domain.model;

import java.util.Objects;

/** Answer from the bank for an authorization or settlement attempt. */
public record BankDecision(Outcome outcome, String reference, String reason) {

    public enum Outcome {
        /** Bank accepted the operation; {@code reference} carries the authorization code. */
        APPROVED,
        /** Business refusal (limit, fraud...). Final: retrying will not change the answer. */
        DECLINED,
        /** Technical failure or open circuit. Temporary: the payment is parked for retry. */
        UNAVAILABLE
    }

    public BankDecision {
        Objects.requireNonNull(outcome, "outcome");
    }

    public static BankDecision approved(String reference) {
        return new BankDecision(Outcome.APPROVED, reference, null);
    }

    public static BankDecision declined(String reason) {
        return new BankDecision(Outcome.DECLINED, null, reason);
    }

    public static BankDecision unavailable(String reason) {
        return new BankDecision(Outcome.UNAVAILABLE, null, reason);
    }
}
