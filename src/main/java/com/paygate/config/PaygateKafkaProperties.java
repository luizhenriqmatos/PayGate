package com.paygate.config;

import com.paygate.domain.model.PaymentEventType;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("paygate.kafka")
public record PaygateKafkaProperties(
        @DefaultValue Topics topics,
        @DefaultValue("1") int partitions,
        @DefaultValue("5s") Duration sendTimeout) {

    public record Topics(
            @DefaultValue("paygate.payments.requested") String requested,
            @DefaultValue("paygate.payments.authorized") String authorized,
            @DefaultValue("paygate.payments.settled") String settled,
            @DefaultValue("paygate.payments.rejected") String rejected) {

        public String forType(PaymentEventType type) {
            return switch (type) {
                case PAYMENT_REQUESTED -> requested;
                case PAYMENT_AUTHORIZED -> authorized;
                case PAYMENT_SETTLED -> settled;
                case PAYMENT_REJECTED -> rejected;
            };
        }
    }
}
