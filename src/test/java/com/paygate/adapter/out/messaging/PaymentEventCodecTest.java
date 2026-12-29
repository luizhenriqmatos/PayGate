package com.paygate.adapter.out.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.paygate.adapter.out.messaging.PaymentEventCodec.MalformedEventException;
import com.paygate.domain.model.PaymentEvent;
import com.paygate.domain.model.PaymentEventType;
import com.paygate.domain.model.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentEventCodecTest {

    private final PaymentEventCodec codec = new PaymentEventCodec(new ObjectMapper().registerModule(new JavaTimeModule()));

    @Test
    void roundTripsEveryField() {
        PaymentEvent event = new PaymentEvent("evt-1", PaymentEventType.PAYMENT_AUTHORIZED, "pay_1", "key-1",
                new BigDecimal("249.90"), "BRL", PaymentStatus.AUTHORIZED, "trace-1", Instant.parse("2026-11-06T12:00:00Z"));

        String json = codec.encode(event);

        assertThat(json).contains("\"type\":\"PaymentAuthorized\"").contains("\"traceId\":\"trace-1\"");
        assertThat(codec.decode(json)).isEqualTo(event);
    }

    @Test
    void toleratesMissingStatus() {
        PaymentEvent event = new PaymentEvent("evt-1", PaymentEventType.PAYMENT_REQUESTED, "pay_1", null, null, null,
                null, null, null);
        assertThat(codec.decode(codec.encode(event)).status()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "{\"eventId\":\"e\",\"type\":\"Unknown\",\"paymentId\":\"p\"}",
            "{\"eventId\":\"e\",\"type\":\"PaymentRequested\"}",
            "{\"eventId\":\"e\",\"type\":\"PaymentRequested\",\"paymentId\":\"p\",\"status\":\"WHAT\"}"
    })
    void rejectsMalformedEvents(String json) {
        assertThatThrownBy(() -> codec.decode(json)).isInstanceOf(MalformedEventException.class);
    }
}
