package com.paygate.adapter.out.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.paygate.application.port.out.PaymentEventPublisher.EventPublicationException;
import com.paygate.config.PaygateKafkaProperties;
import com.paygate.domain.model.PaymentEvent;
import com.paygate.domain.model.PaymentEventType;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaPaymentEventPublisherTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> template = mock(KafkaTemplate.class);
    private final PaygateKafkaProperties properties = new PaygateKafkaProperties(
            new PaygateKafkaProperties.Topics("t.requested", "t.authorized", "t.settled", "t.rejected"),
            1, Duration.ofMillis(100));
    private final KafkaPaymentEventPublisher publisher = new KafkaPaymentEventPublisher(template,
            new PaymentEventCodec(new ObjectMapper().registerModule(new JavaTimeModule())), properties);

    private final PaymentEvent event = new PaymentEvent("evt-1", PaymentEventType.PAYMENT_SETTLED, "pay_1", "k",
            null, "BRL", null, "trace", Instant.now());

    @Test
    void publishesKeyedRecordWithTypeHeaderAndReturnsOffset() {
        ProducerRecord<String, String> sent = new ProducerRecord<>("t.settled", "pay_1", "{}");
        RecordMetadata metadata = new RecordMetadata(new TopicPartition("t.settled", 0), 41, 0, 0, 0, 0);
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(new SendResult<>(sent, metadata)));

        assertThat(publisher.publish(event)).isEqualTo(41L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> record = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(record.capture());
        assertThat(record.getValue().topic()).isEqualTo("t.settled");
        assertThat(record.getValue().key()).isEqualTo("pay_1");
        assertThat(new String(record.getValue().headers().lastHeader("paygate-event-type").value()))
                .isEqualTo("PaymentSettled");
    }

    @Test
    void brokerFailureBecomesPublicationException() {
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("broker down")));

        assertThatThrownBy(() -> publisher.publish(event))
                .isInstanceOf(EventPublicationException.class)
                .hasMessageContaining("t.settled");
    }

    @Test
    void missingAckWithinTimeoutBecomesPublicationException() {
        when(template.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());

        assertThatThrownBy(() -> publisher.publish(event)).isInstanceOf(EventPublicationException.class);
    }

    @Test
    void metadataTimeoutThrownSynchronouslyIsHandled() {
        when(template.send(any(ProducerRecord.class))).thenThrow(new KafkaException("max.block.ms exceeded"));

        assertThatThrownBy(() -> publisher.publish(event)).isInstanceOf(EventPublicationException.class);
    }

    @Test
    void interruptionIsPropagated() {
        when(template.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> publisher.publish(event))
                    .isInstanceOf(EventPublicationException.class)
                    .hasMessageContaining("Interrupted");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
