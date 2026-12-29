package com.paygate.config;

import com.paygate.adapter.out.messaging.PaymentEventCodec.MalformedEventException;
import com.paygate.domain.exception.IllegalPaymentTransitionException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
class KafkaConfig {

    static final String DLT_SUFFIX = ".DLT";

    /** Creates the topics (and their dead-letter twins) at startup if they do not exist. */
    @Bean
    KafkaAdmin.NewTopics paygateTopics(PaygateKafkaProperties properties) {
        PaygateKafkaProperties.Topics t = properties.topics();
        int partitions = properties.partitions();
        return new KafkaAdmin.NewTopics(
                topic(t.requested(), partitions), topic(t.requested() + DLT_SUFFIX, 1),
                topic(t.authorized(), partitions), topic(t.authorized() + DLT_SUFFIX, 1),
                topic(t.settled(), partitions),
                topic(t.rejected(), partitions));
    }

    /**
     * A failing record is retried with exponential backoff (0.5s, 1s, 2s); after that it is
     * moved to {@code <topic>.DLT} so one poison message never blocks the partition.
     * Malformed events and invalid transitions skip the retries: retrying cannot fix them.
     */
    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaOperations<String, String> template) {
        ExponentialBackOff backOff = new ExponentialBackOff(500L, 2.0);
        backOff.setMaxAttempts(3);
        // Partition -1: let the producer pick, so the DLT may have fewer partitions than the source.
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, exception) -> new TopicPartition(record.topic() + DLT_SUFFIX, -1));
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(MalformedEventException.class, IllegalPaymentTransitionException.class);
        return handler;
    }

    private static NewTopic topic(String name, int partitions) {
        return TopicBuilder.name(name).partitions(partitions).replicas(1).build();
    }
}
