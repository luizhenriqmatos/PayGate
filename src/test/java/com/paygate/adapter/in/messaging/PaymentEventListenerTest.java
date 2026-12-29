package com.paygate.adapter.in.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.paygate.adapter.out.messaging.PaymentEventCodec;
import com.paygate.adapter.out.messaging.PaymentEventCodec.MalformedEventException;
import com.paygate.application.port.in.ProcessPaymentEventUseCase;
import com.paygate.domain.model.PaymentEvent;
import com.paygate.domain.model.PaymentEventType;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class PaymentEventListenerTest {

    private final ProcessPaymentEventUseCase useCase = mock(ProcessPaymentEventUseCase.class);
    private final PaymentEventCodec codec = new PaymentEventCodec(new ObjectMapper().registerModule(new JavaTimeModule()));
    private final PaymentEventListener listener = new PaymentEventListener(useCase, codec);

    private ConsumerRecord<String, String> record(String topic, PaymentEventType type) {
        PaymentEvent event = new PaymentEvent("evt-1", type, "pay_1", "k", null, null, null, "trace", Instant.now());
        return new ConsumerRecord<>(topic, 0, 7L, "pay_1", codec.encode(event));
    }

    @Test
    void requestedEventsGoToAuthorization() {
        listener.onPaymentRequested(record("paygate.payments.requested", PaymentEventType.PAYMENT_REQUESTED));
        verify(useCase).authorize(argThat(e -> e.eventId().equals("evt-1")));
    }

    @Test
    void authorizedEventsGoToSettlement() {
        listener.onPaymentAuthorized(record("paygate.payments.authorized", PaymentEventType.PAYMENT_AUTHORIZED));
        verify(useCase).settle(argThat(e -> e.paymentId().equals("pay_1")));
    }

    @Test
    void wrongEventTypeOnTopicIsPoison() {
        assertThatThrownBy(() -> listener.onPaymentRequested(
                record("paygate.payments.requested", PaymentEventType.PAYMENT_SETTLED)))
                .isInstanceOf(MalformedEventException.class)
                .hasMessageContaining("Expected PaymentRequested");
        verifyNoInteractions(useCase);
    }
}
