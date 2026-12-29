package com.paygate.adapter.out.bank;

/** Technical failure talking to the bank (timeout, 5xx, connection refused). Retryable. */
public class BankUnavailableException extends RuntimeException {

    public BankUnavailableException(String message) {
        super(message);
    }
}
