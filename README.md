# PayGate

**Engineering prototype · Java / Spring Boot · simulated payments**

PayGate explores reliable payment processing: accepting a request, recording its state,
delivering asynchronous events, and recovering from dependency failures. The provider
is simulated. No real funds, payment credentials or production traffic are involved.

## Design

- Java 21 and Spring Boot, with domain and application ports separated from infrastructure adapters.
- PostgreSQL and Flyway migrations, optimistic locking, API idempotency keys and consumer event deduplication.
- Transactional outbox and Kafka delivery with retry. Delivery is at least once, not exactly once; consumers must deduplicate.
- Resilience4j circuit breaker and retry around the simulated provider; recovery scheduler and persisted simulator ledger.
- Micrometer, Prometheus, Grafana and Zipkin for local observation.
- Unit, Testcontainers integration, API smoke and operations-panel tests. See [test plan](docs/TEST_PLAN.md).

## Run the local demonstration

Requires Docker with Compose and Node.js 22+ in an isolated development environment.
The Compose configuration maps services to loopback only and explicitly enables simulation controls and observability for the local demo. Direct application startup binds to loopback by default, keeps demo controls disabled and exposes only basic health/info. Do not expose this prototype to the internet.

~~~bash
docker compose up -d --build --wait
node scripts/e2e-smoke.mjs
node scripts/ops-test.mjs
docker compose down
~~~

- Operations panel: http://localhost:8080/ops.html
- API: http://localhost:8080 · Grafana: http://localhost:3001/d/paygate-overview
- Prometheus: http://localhost:9090 · Zipkin: http://localhost:9411

Try creating a fictitious payment, waiting for settlement, replaying its exact key and body,
then simulating a bank outage and recovery. Use only sample data; the controls are unauthenticated
and shared within one local instance. A lost simulated provider response exercises recovery of the
same persisted provider operation. Do not use this prototype for actual transactions.

## Reproduce the verification

With JDK 21, Maven 3.9+ and Docker:

~~~bash
mvn test
mvn clean verify
~~~

The first command runs isolated unit tests. The second also runs PostgreSQL and
Kafka Testcontainers, producing a combined JaCoCo report at
target/site/jacoco/index.html. The configured coverage targets are 85% lines
and 75% branches, **not measured results**. GitHub Actions runs the backend checks,
full local Compose E2E, operations-panel stub test and landing build.
Inspect the [workflow results](../../actions) for the exact commit and environment.
Historical load-test or coverage figures are intentionally not presented as verified benchmarks.

## Architecture

~~~mermaid
flowchart LR
  REST[REST API] --> APP[Application ports and domain]
  KIN[Kafka listeners] --> APP
  JOB[Recovery scheduler] --> APP
  APP --> DB[PostgreSQL + outbox]
  DB --> RELAY[Outbox relay]
  RELAY --> K[Kafka]
  K --> KIN
  APP --> BANK[Simulated provider + Resilience4j]
  APP --> MET[Micrometer]
~~~

See [decision record and limitations](docs/ADR-001.md), [API usage](docs/API_USAGE.md),
and [test plan](docs/TEST_PLAN.md).
The optional static landing page is purely a browser illustration; it never sends payments,
and its graphics do not display live measurements.

~~~bash
cd landing
npm ci
npm run build
npm run dev
~~~

## Scope and safety

This is a local development prototype, not a certified, regulated or production payment system.
The simulated provider shares PostgreSQL with the application; production integration would need
provider-side idempotency and reconciliation, authentication and authorization, secrets management,
retention policy, independent failure domains, operational monitoring and security review.
Local settings include demo passwords and anonymous dashboard access. Never reuse these settings
in a public or production environment.

Source is shared for review as part of the developer portfolio. No new open-source license is
granted here; original third-party dependency licenses apply independently.

**Português:** protótipo de engenharia backend, com pagamentos simulados, idempotência,
outbox transacional e observabilidade. Resultados verificáveis dependem dos testes da revisão
publicada, não de números históricos ou dados fictícios.

[Developer profile](https://github.com/luizhenriqmatos)
