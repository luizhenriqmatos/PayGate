package com.paygate.it;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("IT-05..09 · idempotency on the API and on the Kafka consumers")
class IdempotencyIT extends AbstractIntegrationTest {

    @Autowired KafkaTemplate<String, String> kafkaTemplate;
    @Autowired MeterRegistry meterRegistry;

    @Test
    @DisplayName("IT-05 · same Idempotency-Key twice: 202 then 200 replay, one row, one bank authorization")
    void retriedRequestDoesNotChargeTwice() {
        String key = uniqueKey("retry");
        String body = "{\"paymentId\":\"pay_%s\",\"amount\":99.90,\"currency\":\"BRL\"}".formatted(key);

        ResponseEntity<Map<String, Object>> first = post(key, body);
        String paymentId = (String) first.getBody().get("paymentId");
        awaitStatus(paymentId, "SETTLED");
        ResponseEntity<Map<String, Object>> second = post(key, body);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(second.getBody()).containsEntry("paymentId", paymentId)
                .containsEntry("status", "SETTLED")
                .containsEntry("replayed", true);
        assertThat(jdbc.queryForObject("select count(*) from payments where idempotency_key = ?", Integer.class, key))
                .isOne();
        verify(bankClient, times(1)).authorize(eq(paymentId), any(), any());
    }

    @Test
    @DisplayName("IT-06 · same key with a different body is refused with 409")
    void keyReuseWithDifferentBodyIsConflict() {
        String key = uniqueKey("reuse");
        createPayment(key, "10.00");

        ResponseEntity<Map<String, Object>> reused = createPayment(key, "11.00");

        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(reused.getBody()).containsEntry("type", "https://paygate.dev/problems/idempotency-conflict");
    }

    @Test
    @DisplayName("IT-07 · 8 simultaneous requests with one key: exactly one payment is created")
    void concurrentDuplicatesCreateOnePayment() throws Exception {
        String key = uniqueKey("race");
        String body = "{\"paymentId\":\"pay_%s\",\"amount\":15.00,\"currency\":\"BRL\"}".formatted(key);
        int clients = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<ResponseEntity<Map<String, Object>>>> calls = IntStream.range(0, clients)
                .<Callable<ResponseEntity<Map<String, Object>>>>mapToObj(i -> () -> {
                    start.await();
                    return post(key, body);
                })
                .toList();

        List<ResponseEntity<Map<String, Object>>> responses;
        try (ExecutorService pool = Executors.newFixedThreadPool(clients)) {
            List<Future<ResponseEntity<Map<String, Object>>>> futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            responses = futures.stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
        }

        assertThat(responses).extracting(ResponseEntity::getStatusCode)
                .containsOnly(HttpStatus.ACCEPTED, HttpStatus.OK)
                .filteredOn(HttpStatus.ACCEPTED::equals).hasSize(1);
        assertThat(responses).extracting(r -> r.getBody().get("paymentId")).containsOnly("pay_" + key);
        assertThat(jdbc.queryForObject("select count(*) from payments where idempotency_key = ?", Integer.class, key))
                .isOne();
    }

    @Test
    @DisplayName("IT-08 · Kafka redelivers PaymentRequested: the consumer ignores it, the bank is called once")
    void redeliveredEventIsIgnored() {
        String key = uniqueKey("redeliver");
        String paymentId = (String) createPayment(key, "42.00").getBody().get("paymentId");
        awaitStatus(paymentId, "SETTLED");
        double duplicatesBefore = duplicates();

        ConsumerRecord<String, String> original = awaitRecord("paygate.payments.requested",
                r -> paymentId.equals(r.key()));
        kafkaTemplate.send("paygate.payments.requested", original.key(), original.value()); // same eventId again

        await().atMost(TIMEOUT).until(() -> duplicates() > duplicatesBefore);
        verify(bankClient, times(1)).authorize(eq(paymentId), any(), any());
        assertThat(getPayment(paymentId).getBody()).containsEntry("status", "SETTLED");
    }

    @Test
    @DisplayName("IT-09 · poison message goes to the dead-letter topic instead of blocking the partition")
    void malformedEventGoesToDeadLetterTopic() {
        String marker = uniqueKey("poison");
        kafkaTemplate.send("paygate.payments.requested", marker, "{not json " + marker);

        ConsumerRecord<String, String> dead = awaitRecord("paygate.payments.requested.DLT", r -> marker.equals(r.key()));

        assertThat(dead.value()).contains(marker);
        assertThat(header(dead, "kafka_dlt-exception-fqcn")).isPresent();

        // The partition keeps flowing: a valid payment sent afterwards still settles.
        String paymentId = (String) createPayment(uniqueKey("after-poison"), "5.00").getBody().get("paymentId");
        awaitStatus(paymentId, "SETTLED");
    }

    private double duplicates() {
        var counter = meterRegistry.find("paygate.payment.events")
                .tag("type", "PaymentRequested").tag("direction", "duplicate").counter();
        return counter == null ? 0 : counter.count();
    }
}
