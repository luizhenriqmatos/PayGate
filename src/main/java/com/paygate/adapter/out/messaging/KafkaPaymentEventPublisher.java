package com.paygate.adapter.out.messaging;

import com.paygate.application.port.out.PaymentEventPublisher;
import com.paygate.config.PaygateKafkaProperties;
import com.paygate.domain.model.PaymentEvent;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
class KafkaPaymentEventPublisher implements PaymentEventPublisher {

    static final String EVENT_TYPE_HEADER = "paygate-event-type";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final PaymentEventCodec codec;
    private final PaygateKafkaProperties properties;

    KafkaPaymentEventPublisher(KafkaTemplate<String, String> kafkaTemplate, PaymentEventCodec codec,
                               PaygateKafkaProperties properties) {
        this.kafkaTemplate = kafkaTemplate;
        this.codec = codec;
        this.properties = properties;
    }

    @Override
    public long publish(PaymentEvent event) {
        String topic = properties.topics().forType(event.type());
        // Key = paymentId: every event of one payment lands on the same partition, in order.
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, event.paymentId(), codec.encode(event));
        record.headers().add(EVENT_TYPE_HEADER, event.type().eventName().getBytes(StandardCharsets.UTF_8));
        try {
            SendResult<String, String> result = kafkaTemplate.send(record)
                    .get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
            return result.getRecordMetadata().offset();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EventPublicationException("Interrupted while publishing " + event.eventId(), e);
        } catch (ExecutionException | TimeoutException | KafkaException e) {
            throw new EventPublicationException("Could not publish %s to %s".formatted(event.eventId(), topic), e);
        }
    }
}
