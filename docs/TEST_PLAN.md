# PayGate · Validation plan (v1.2.0)

This document describes the checks supplied by the source, not a claim that the
current revision has passed them. Historic numbers from an earlier version are
omitted because no equivalent report for this revision was supplied.

## Reproduction

Requirements: JDK 21, Maven 3.9+, Docker with Compose and Node 22+. All data are
fictitious. Run on an isolated local machine or on the repository CI runner.

| Scope | Command | What the result means |
|---|---|---|
| Unit | mvn test | JUnit / Mockito, isolated classes |
| Integration and coverage | mvn clean verify | PostgreSQL and Kafka Testcontainers; JaCoCo combined reports, line target 85%, branch target 75% |
| Local E2E | docker compose up -d --build --wait, then node scripts/e2e-smoke.mjs | Full stack with simulated provider |
| Operations UI | node scripts/ops-test.mjs | Stub API: replay, controls, polling and rendering |
| Optional browser | python scripts/ops-browser.py | Python Playwright and Chromium, simulated API |
| Landing | cd landing && npm ci && npm run build | Static browser demo builds; no banking traffic |

After the local E2E run, use docker compose down. Do not remove other projects'
containers or volumes; down -v is only for a dedicated disposable environment.

## Defensive regression checks

- Demo endpoints require explicit opt-in; invalid or excessive artificial latency is rejected before changing state.
- Concurrent partial configuration changes preserve both mode and latency.
- Malformed GET identifiers fail validation before invoking lookup.
- A failed outbox transaction does not prevent the next eligible event from being tried; no acknowledgement is fabricated.

## Integration cases in source

- PaymentLifecycleIT: lifecycle events, rejection, IDs and request validation.
- IdempotencyIT: replay, conflicting bodies, concurrent requests, repeated event and dead-letter behavior.
- PersistenceIT: unique constraints, optimistic version checks, atomic processed event markers, recovery query.
- ResilienceIT: simulated provider outage, retry and circuit breaker, recovery and readiness.
- ObservabilityIT: metrics and migration checks.
- DeliveryIT: lost simulated provider response, concurrent bank operation, transactional rollback and concurrent outbox relay.

The checked-in configuration uses PostgreSQL 16 and Kafka 3.8 Testcontainers,
not external financial providers. Concurrent relay checks use threads in one
process; independent processes remain to be validated.

## E2E checks

The smoke script defines 13 labeled scenarios covering readiness, acceptance,
settlement, idempotent replay, conflicting request, validation, limit rejection,
provider outage, recovery, metrics, Prometheus, Grafana and Zipkin. CI requires
all observability services (no optional skip in the full stack).
Local execution may report unavailable observability services as skipped;
a skipped check is not an approved check.

## Evidence

Inspect the workflow log and artifacts for the exact commit. On a local run,
retain Maven Surefire/Failsafe XML, JaCoCo report and E2E output.
The JaCoCo numbers above are configured thresholds, not observed coverage.
No throughput, latency, production uptime or loss-free real-money guarantee
has been demonstrated by this revision. See [ADR-001](ADR-001.md) for limits.
