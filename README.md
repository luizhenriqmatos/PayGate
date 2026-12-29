# PayGate

**Payment processing prototype · Java / Spring Boot**

PayGate is an engineering study of reliable payment workflows. It explores how to prevent duplicate processing, preserve transaction state and recover from dependency failures.

## Design

The prototype explores:

- Java 21 and Spring Boot with hexagonal architecture.
- Asynchronous payment authorization and settlement using Apache Kafka.
- Idempotency at request and consumer boundaries.
- PostgreSQL with Flyway migrations.
- Fault isolation and recovery with Resilience4j.
- Traceability and metrics using observability tooling.
- Automated unit and integration testing, including Testcontainers.

## Current status

This public repository currently contains design documentation. A local source archive exists, but source publication and reproducible CI results are pending review. Historical benchmark and code-coverage figures are not independently reproducible from this repository, so they are not presented as verified results.

PayGate uses a simulated payment provider. It is not a payment service in production and is not connected to real financial transactions.

**Next milestone:** review the source and configuration, publish a safe reproducible example, execute the unit and integration suite, and document the results with the exact commit and test environment.

## Português

Protótipo de engenharia de pagamentos, com foco em idempotência, resiliência e observabilidade. A proposta técnica está documentada; publicação do código e resultados reproduzíveis ainda estão pendentes. O processamento é simulado.

[Developer profile](https://github.com/luizhenriqmatos)
