package com.paygate.application.port.in;

import com.paygate.domain.model.Payment;

import java.math.BigDecimal;

public interface CreatePaymentUseCase {

    CreatePaymentResult create(CreatePaymentCommand command);

    /**
     * @param paymentId optional; generated when null
     * @param traceId   trace of the HTTP request, propagated into every event
     */
    record CreatePaymentCommand(String idempotencyKey, String paymentId, BigDecimal amount,
                                String currency, String traceId) {
    }

    /**
     * @param kafkaOffset offset of the PaymentRequested event, null when replayed or when
     *                    publishing failed (event buffered in outbox)
     * @param replayed    true when the Idempotency-Key was already known
     */
    record CreatePaymentResult(Payment payment, Long kafkaOffset, boolean replayed) {

        public static CreatePaymentResult accepted(Payment payment, Long offset) {
            return new CreatePaymentResult(payment, offset, false);
        }

        public static CreatePaymentResult replayed(Payment payment) {
            return new CreatePaymentResult(payment, null, true);
        }
    }
}
