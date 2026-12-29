package com.paygate.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("IT-16..17 · Prometheus metrics and schema migration")
class ObservabilityIT extends AbstractIntegrationTest {

    @Test
    @DisplayName("IT-16 · /actuator/prometheus exposes HTTP, business, bank and breaker series")
    void prometheusScrapeContainsPaygateSeries() {
        String paymentId = (String) createPayment(uniqueKey("metrics"), "7.77").getBody().get("paymentId");
        awaitStatus(paymentId, "SETTLED");

        ResponseEntity<String> scrape = http.getForEntity("/actuator/prometheus", String.class);

        assertThat(scrape.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(scrape.getBody())
                .contains("http_server_requests_seconds_bucket")
                .contains("paygate_payment_events_total{")
                .contains("direction=\"published\"", "type=\"PaymentSettled\"")
                .contains("paygate_payments_status_total{")
                .contains("paygate_bank_calls_seconds_count{")
                .contains("resilience4j_circuitbreaker_state{")
                .contains("application=\"paygate\"");
    }

    @Test
    @DisplayName("IT-17 · Flyway applied V1 and Hibernate validated the schema")
    void flywayMigrationApplied() {
        Map<String, Object> migration = jdbc.queryForMap(
                "select version, success from flyway_schema_history where version = '1'");
        assertThat(migration).containsEntry("success", true);
    }
}
