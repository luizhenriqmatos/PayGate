package com.paygate.application.port.out;

import com.paygate.domain.model.PaymentEvent;

public interface PaymentEventPublisher {

    /**
     * Publishes and waits for the broker acknowledgement.
     *
     * @return offset assigned by the broker
     * @throws EventPublicationException when the broker did not acknowledge in time
     */
    long publish(PaymentEvent event);

    class EventPublicationException extends RuntimeException {
        public EventPublicationException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
