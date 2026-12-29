# Como usar o PayGate

O PayGate recebe um pedido de pagamento, responde na hora que **aceitou** o pedido e termina o processamento em segundo plano: pede autorização ao banco e depois a liquidação (o "settlement", quando o dinheiro de fato é transferido). Essas etapas conversam por eventos no Kafka.

O banco é **simulado**: nenhum dinheiro real é movimentado. Use uma instância local isolada, somente valores fictícios. A API e os controles de simulação não possuem autenticação.

## 1. Subir tudo

Pré-requisito: Docker Desktop ligado.

```bash
docker compose up -d --build
```

| Serviço | Endereço | Para quê |
|---------|----------|----------|
| API | http://localhost:8080 | os endpoints abaixo |
| Grafana | http://localhost:3001/d/paygate-overview | dashboard (abre sem login; admin: `admin`/`admin`) |
| Prometheus | http://localhost:9090 | séries de métricas cruas |
| Zipkin | http://localhost:9411 | caminho de cada pagamento (traces) |
| PostgreSQL | `localhost:5432` (db/usuário/senha `paygate`) | dados |
| Kafka | `localhost:9092` | eventos |

Para desligar: `docker compose down` (adicione `-v` para apagar os dados).

## 2. Criar um pagamento

```bash
curl -i -X POST http://localhost:8080/api/v1/payments \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: pedido-123' \
  -d '{"paymentId":"pay_7f3a2c91c","amount":249.90,"currency":"BRL"}'
```

- `Idempotency-Key` (**obrigatório**): um identificador que *você* escolhe para este pedido. Se a rede cair e você reenviar com a mesma chave, o PayGate devolve o resultado original em vez de cobrar de novo.
- `paymentId` (opcional): se não enviar, o servidor gera um (`pay_...`).
- `amount`: maior que zero, no máximo 2 casas decimais.
- `currency`: código ISO-4217 de 3 letras (`BRL`, `USD`, `EUR`...).

Exemplo de resposta `202 Accepted` (aceito, processamento continua; `kafkaOffset` pode ser nulo se a confirmação imediata do broker estiver indisponível):

```json
{
  "paymentId": "pay_7f3a2c91c",
  "idempotencyKey": "pedido-123",
  "status": "PROCESSING",
  "amount": 249.90,
  "currency": "BRL",
  "traceId": "6aedd44a724e14f81b0ccdce0c9df5c6",
  "kafkaOffset": 0,
  "replayed": false,
  "createdAt": "2026-11-06T13:21:14.173Z",
  "updatedAt": "2026-11-06T13:21:14.173Z"
}
```

Headers úteis da resposta: `Location` (onde consultar), `X-Trace-Id` (o mesmo `traceId`, para rastrear no Zipkin).

## 3. Consultar

```bash
curl http://localhost:8080/api/v1/payments/pay_7f3a2c91c
```

Consulte até chegar a um estado final. O tempo depende do ambiente e das dependências; não há SLA medido.

| Status | Significado | É final? |
|--------|-------------|----------|
| `PROCESSING` | aceito, aguardando o banco autorizar | não |
| `AUTHORIZED` | banco autorizou, aguardando liquidação | não |
| `SETTLED` | liquidado | **sim** |
| `REJECTED` | banco recusou (ex.: `LIMIT_EXCEEDED` acima de 10.000,00) | **sim** |
| `PENDING_RETRY` | autorização temporariamente indisponível; elegível à recuperação | não |

## 4. Respostas de erro

Todas no formato padrão *Problem Details* (`application/problem+json`):

| Código | Quando |
|--------|--------|
| `400` | corpo inválido (com `errors` por campo) ou falta `Idempotency-Key` |
| `404` | `paymentId` não existe |
| `409` | a mesma `Idempotency-Key` foi usada com outro corpo, ou o `paymentId` pertence a outra chave |
| `422` | moeda com formato certo mas inexistente (ex.: `ZZZ`) |

Reenviar exatamente o mesmo pedido com a mesma chave devolve `200 OK` com o header `Idempotent-Replayed: true`.

## 5. Simular queda do banco

Este endpoint existe só para demonstração e testes. Está desabilitado por padrão (inclusive se a propriedade estiver ausente); o Compose local faz opt-in explícito. O limite aceito de latência artificial é de 0 a 5000 ms, para evitar bloqueios indefinidos.

```bash
# derrubar
curl -X PUT http://localhost:8080/api/v1/simulation/bank -H 'Content-Type: application/json' -d '{"mode":"DOWN"}'
# deixar lento (500 ms por chamada)
curl -X PUT http://localhost:8080/api/v1/simulation/bank -H 'Content-Type: application/json' -d '{"latencyMs":500}'
# normalizar
curl -X PUT http://localhost:8080/api/v1/simulation/bank -H 'Content-Type: application/json' -d '{"mode":"HEALTHY","latencyMs":0}'
# ver estado do banco e do circuit breaker
curl http://localhost:8080/api/v1/simulation/bank
```

O que acontece com o banco `DOWN`:

1. Cada chamada ao banco é tentada até 3 vezes (Retry).
2. Depois de 5 chamadas com mais de 50% de falha, o **circuit breaker abre**: o PayGate para de chamar o banco por 10 s e responde na hora.
3. O **fallback** marca o pagamento como `PENDING_RETRY` (nada de erro 500 para o cliente).
4. Depois dos 10 s o breaker fica `HALF_OPEN` e deixa 3 chamadas de teste passarem.
5. Um **job de recuperação** (a cada 15 s) reenvia os pagamentos parados há mais de 30 s. Autorizações pendentes são elegíveis à recuperação, e liquidação adiada permanece AUTHORIZED. Confira o estado final; não há garantia de liquidação se o provedor continuar indisponível ou rejeitar a operação.

## 6. Eventos Kafka

| Tópico | Evento | Quem consome |
|--------|--------|--------------|
| `paygate.payments.requested` | `PaymentRequested` | autorizador (grupo `paygate-authorizer`) |
| `paygate.payments.authorized` | `PaymentAuthorized` | liquidação (grupo `paygate-settlement`) |
| `paygate.payments.settled` | `PaymentSettled` | sistemas externos |
| `paygate.payments.rejected` | `PaymentRejected` | sistemas externos |
| `*.DLT` | mensagens que falharam 3 vezes ou estão malformadas | análise manual |

A chave da mensagem é o `paymentId`, com ordenação por partição de cada tópico, não ordem global entre tópicos. Cada evento tem um `eventId` único; o consumidor grava os `eventId` já processados e ignora repetições (o Kafka garante entrega "pelo menos uma vez", ou seja, pode entregar duplicado).

Para ver as mensagens:

```bash
docker exec -it paygate-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic paygate.payments.settled --from-beginning
```

## 7. Observabilidade

- `GET /actuator/health` — saúde da API, do banco de dados e do circuit breaker.
- `GET /actuator/prometheus` — métricas no formato do Prometheus. As principais:
  - `paygate_payment_events_total{type, direction}` — eventos publicados/consumidos/duplicados/falhos
  - `paygate_payments_status_total{status}` — pagamentos que chegaram a cada status
  - `paygate_bank_calls_seconds{operation, outcome}` — latência das chamadas ao banco
  - `resilience4j_circuitbreaker_state{name="bankAdapter", state}` — estado do breaker
  - `http_server_requests_seconds` — latência e erros HTTP
- **TraceID**: cada requisição ganha um `traceId` que viaja nos headers do Kafka até os consumidores. Ele aparece na resposta, nos logs (`[<traceId>-<spanId>]` em cada linha), no banco (`payments.trace_id`), nos eventos e no Zipkin. No Grafana, os pontos sobre o gráfico de latência (*exemplars*) carregam o `trace_id`: clicar abre o trace no Zipkin.

## 8. Configuração (variáveis de ambiente)

| Variável | Padrão | Uso |
|----------|--------|-----|
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/paygate` | conexão PostgreSQL |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | `paygate` / `paygate` | credenciais |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | broker Kafka |
| `ZIPKIN_ENABLED` / `ZIPKIN_ENDPOINT` | `false` / `http://localhost:9411/api/v2/spans` | envio de traces |
| `BANK_MODE` | `HEALTHY` | modo inicial do banco simulado |
| `APP_ENVIRONMENT` | `local` | tag `environment` nas métricas |

## 9. Rodar a API fora do Docker

```bash
docker compose up -d postgres kafka     # só as dependências
mvn spring-boot:run   # localhost, controles de simulação desabilitados
```

## 10. Landing page

```bash
cd landing
npm install
npm run dev        # http://localhost:3000
```

Para testar os controles em uma execução direta isolada, configure explicitamente `PAYGATE_SIMULATION_ENABLED=true`; o Compose local já o faz, além da observabilidade. Não use essa opção em hosts públicos.

O "Kafka transaction lab" da landing page é uma animação no navegador: não chama a API, não envia pagamentos e não apresenta métricas medidas.
