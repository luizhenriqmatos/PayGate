package com.paygate.it;

import com.paygate.adapter.out.bank.BankSimulation;
import com.paygate.adapter.out.bank.SimulatedBankClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;

import static org.awaitility.Awaitility.await;

/**
 * Base for integration tests: one PostgreSQL and one Kafka container for the whole run
 * ("singleton containers"), so the Spring context is built once and cached across classes.
 *
 * <p>Timings are shortened (breaker opens/half-opens in 1s, retries 10ms apart) and the
 * recovery scheduler is off: tests call the recovery use case explicitly for determinism.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "paygate.recovery.enabled=false",
        "paygate.simulation.enabled=true",
        "management.endpoint.health.show-details=always",
        "management.endpoints.web.exposure.include=health,info,prometheus,metrics,circuitbreakers,circuitbreakerevents",
        "paygate.recovery.stale-after=0s",
        "paygate.kafka.partitions=1",
        "resilience4j.circuitbreaker.instances.bankAdapter.wait-duration-in-open-state=1s",
        "resilience4j.retry.instances.bankAdapter.wait-duration=10ms",
        "resilience4j.retry.instances.bankAdapter.enable-exponential-backoff=false"
})
@AutoConfigureObservability
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
    }

    protected static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired protected TestRestTemplate http;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected BankSimulation bankSimulation;
    @Autowired protected CircuitBreakerRegistry circuitBreakers;

    /** Real bank simulator, wrapped so tests can count calls. Reset after every test. */
    @MockitoSpyBean protected SimulatedBankClient bankClient;

    @BeforeEach
    void resetSharedState() {
        bankSimulation.update(BankSimulation.Mode.HEALTHY, Duration.ZERO);
        breaker().reset();
    }

    protected CircuitBreaker breaker() {
        return circuitBreakers.circuitBreaker("bankAdapter");
    }

    // ------------------------------------------------------------------ HTTP helpers

    protected static String uniqueKey(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    protected ResponseEntity<Map<String, Object>> post(String idempotencyKey, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return http.exchange("/api/v1/payments", HttpMethod.POST, new HttpEntity<>(json, headers),
                new ParameterizedTypeReference<>() { });
    }

    protected ResponseEntity<Map<String, Object>> createPayment(String key, String amount) {
        return post(key, "{\"amount\":%s,\"currency\":\"BRL\"}".formatted(amount));
    }

    protected ResponseEntity<Map<String, Object>> getPayment(String paymentId) {
        return http.exchange("/api/v1/payments/" + paymentId, HttpMethod.GET, null,
                new ParameterizedTypeReference<>() { });
    }

    protected Map<String, Object> awaitStatus(String paymentId, String status) {
        return await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(200))
                .until(() -> getPayment(paymentId).getBody(), body -> body != null && status.equals(body.get("status")));
    }

    // ------------------------------------------------------------------ Kafka helpers

    /** Reads {@code topic} from the beginning until a record matches, or fails after the timeout. */
    protected ConsumerRecord<String, String> awaitRecord(String topic, Predicate<ConsumerRecord<String, String>> match) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-reader-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (match.test(record)) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("No matching record on " + topic + " within " + TIMEOUT);
    }

    protected Optional<String> header(ConsumerRecord<String, String> record, String name) {
        return Optional.ofNullable(record.headers().lastHeader(name)).map(h -> new String(h.value()));
    }
}
