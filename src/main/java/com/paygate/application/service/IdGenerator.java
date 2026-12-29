package com.paygate.application.service;

import java.util.UUID;

public interface IdGenerator {

    String newPaymentId();

    String newEventId();

    static IdGenerator random() {
        return new IdGenerator() {
            @Override
            public String newPaymentId() {
                return "pay_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            }

            @Override
            public String newEventId() {
                return UUID.randomUUID().toString();
            }
        };
    }
}
