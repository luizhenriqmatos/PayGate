package com.paygate.domain.model;

public enum PaymentEventType {
    PAYMENT_REQUESTED("PaymentRequested"),
    PAYMENT_AUTHORIZED("PaymentAuthorized"),
    PAYMENT_SETTLED("PaymentSettled"),
    PAYMENT_REJECTED("PaymentRejected");

    private final String eventName;

    PaymentEventType(String eventName) {
        this.eventName = eventName;
    }

    /** Name used on the wire and in metrics, e.g. {@code PaymentRequested}. */
    public String eventName() {
        return eventName;
    }
}
