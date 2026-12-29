package com.paygate.adapter.out.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygate.domain.model.PaymentEvent;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

/**
 * JSON wire format of payment events. The wire uses event names ({@code PaymentRequested})
 * instead of Java enum names so other services do not depend on our code.
 */
@Component
public class PaymentEventCodec {

    private final ObjectMapper objectMapper;

    public PaymentEventCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String encode(PaymentEvent event) {
        try {
            return objectMapper.writeValueAsString(new Message(event.eventId(), event.type().eventName(),
                    event.paymentId(), event.idempotencyKey(), event.amount(), event.currency(),
                    event.status() == null ? null : event.status().name(), event.traceId(), event.occurredAt()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize event " + event.eventId(), e);
        }
    }

    public PaymentEvent decode(String json) {
        try {
            Message m = objectMapper.readValue(json, Message.class);
            return new PaymentEvent(m.eventId(), typeOf(m.type()), m.paymentId(), m.idempotencyKey(), m.amount(),
                    m.currency(), m.status() == null ? null : PaymentStatus.valueOf(m.status()), m.traceId(),
                    m.occurredAt());
        } catch (JsonProcessingException | IllegalArgumentException | NullPointerException e) {
            throw new MalformedEventException("Invalid payment event: " + e.getMessage(), e);
        }
    }

    private static PaymentEventType typeOf(String name) {
        return Arrays.stream(PaymentEventType.values())
                .filter(t -> t.eventName().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown event type " + name));
    }

    record Message(String eventId, String type, String paymentId, String idempotencyKey, BigDecimal amount,
                   String currency, String status, String traceId, Instant occurredAt) {
    }

    /** Poison message: retrying cannot fix it, so it goes straight to the dead-letter topic. */
    public static class MalformedEventException extends RuntimeException {
        public MalformedEventException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
