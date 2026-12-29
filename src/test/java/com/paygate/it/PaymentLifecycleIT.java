package com.paygate.it;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("IT-01..04 · payment lifecycle over real HTTP, PostgreSQL and Kafka")
class PaymentLifecycleIT extends AbstractIntegrationTest {

    @Test
    @DisplayName("IT-01 · POST -> PaymentRequested -> PaymentAuthorized -> PaymentSettled, one trace id end to end")
    void paymentIsAuthorizedAndSettledAsynchronously() {
        String key = uniqueKey("happy");
        String paymentId = "pay_" + key;

        ResponseEntity<Map<String, Object>> created = post(key,
                "{\"paymentId\":\"%s\",\"amount\":249.90,\"currency\":\"brl\"}".formatted(paymentId));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        Map<String, Object> body = created.getBody();
        assertThat(body).containsEntry("paymentId", paymentId)
                .containsEntry("status", "PROCESSING")
                .containsEntry("currency", "BRL")
                .containsEntry("replayed", false)
                .containsKey("kafkaOffset");
        String traceId = (String) body.get("traceId");
        assertThat(created.getHeaders().getFirst("X-Trace-Id")).isEqualTo(traceId);
        assertThat(created.getHeaders().getLocation()).hasPath("/api/v1/payments/" + paymentId);

        Map<String, Object> settled = awaitStatus(paymentId, "SETTLED");
        assertThat((String) settled.get("authorizationCode")).matches("AUTH-\\d{6}");
        assertThat(settled).containsEntry("traceId", traceId).doesNotContainKey("failureReason");

        // Persisted state and consumer-side idempotency records
        assertThat(jdbc.queryForObject("select status from payments where id = ?", String.class, paymentId))
                .isEqualTo("SETTLED");
        assertThat(jdbc.queryForList("select event_type from processed_events where payment_id = ? order by processed_at",
                String.class, paymentId)).containsExactly("PaymentRequested", "PaymentAuthorized");

        // Downstream consumers receive PaymentSettled with the original trace id
        ConsumerRecord<String, String> settledEvent = awaitRecord("paygate.payments.settled",
                r -> paymentId.equals(r.key()));
        assertThat(settledEvent.value()).contains("\"type\":\"PaymentSettled\"")
                .contains("\"traceId\":\"" + traceId + "\"");
        assertThat(header(settledEvent, "paygate-event-type")).contains("PaymentSettled");
    }

    @Test
    @DisplayName("IT-02 · amount above the bank limit is REJECTED and PaymentRejected is published")
    void bankDeclineIsFinal() {
        String key = uniqueKey("declined");
        String paymentId = (String) createPayment(key, "25000.00").getBody().get("paymentId");

        Map<String, Object> rejected = awaitStatus(paymentId, "REJECTED");

        assertThat(rejected).containsEntry("failureReason", "LIMIT_EXCEEDED");
        assertThat(awaitRecord("paygate.payments.rejected", r -> paymentId.equals(r.key())).value())
                .contains("\"type\":\"PaymentRejected\"");
    }

    @Test
    @DisplayName("IT-03 · server generates the payment id when the client omits it")
    void serverGeneratesPaymentId() {
        ResponseEntity<Map<String, Object>> created = createPayment(uniqueKey("generated"), "10");

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat((String) created.getBody().get("paymentId")).startsWith("pay_").hasSize(24);
    }

    @Test
    @DisplayName("IT-04 · contract errors: 400 invalid body / missing key, 422 unknown currency, 404 unknown id")
    void contractErrors() {
        ResponseEntity<Map<String, Object>> invalid = post(uniqueKey("bad"), "{\"amount\":0,\"currency\":\"BR\"}");
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        @SuppressWarnings("unchecked")
        Map<String, Object> errors = (Map<String, Object>) invalid.getBody().get("errors");
        assertThat(errors).containsKeys("amount", "currency");

        assertThat(post(null, "{\"amount\":1,\"currency\":\"BRL\"}").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map<String, Object>> unknownCurrency = post(uniqueKey("zzz"), "{\"amount\":1,\"currency\":\"ZZZ\"}");
        assertThat(unknownCurrency.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<Map<String, Object>> missing = getPayment("pay_does_not_exist");
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missing.getBody()).containsEntry("detail", "Payment pay_does_not_exist not found");
    }
}
