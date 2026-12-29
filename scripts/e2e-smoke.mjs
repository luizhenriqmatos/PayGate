#!/usr/bin/env node
// PayGate end-to-end smoke test against a running stack (docker compose up -d --build).
// Zero dependencies: Node 18+ only (uses the built-in fetch).
//
//   node scripts/e2e-smoke.mjs
//
// Env overrides: API_URL, PROMETHEUS_URL, GRAFANA_URL, ZIPKIN_URL, E2E_TIMEOUT_S

const API = process.env.API_URL ?? 'http://localhost:8080';
const PROMETHEUS = process.env.PROMETHEUS_URL ?? 'http://localhost:9090';
const GRAFANA = process.env.GRAFANA_URL ?? 'http://localhost:3001';
const ZIPKIN = process.env.ZIPKIN_URL ?? 'http://localhost:9411';
const STRICT_OBSERVABILITY = process.env.E2E_REQUIRE_OBSERVABILITY === '1';
const TIMEOUT_MS = Number(process.env.E2E_TIMEOUT_S ?? 120) * 1000;

const run = Date.now().toString(36);
const results = [];
const context = {};

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function http(method, url, { body, headers = {} } = {}) {
  const res = await fetch(url, {
    method,
    headers: { 'Content-Type': 'application/json', ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = text ? JSON.parse(text) : undefined; } catch { json = undefined; }
  return { status: res.status, headers: res.headers, json, text };
}

const createPayment = (key, body) =>
  http('POST', `${API}/api/v1/payments`, { body, headers: key ? { 'Idempotency-Key': key } : {} });
const getPayment = (id) => http('GET', `${API}/api/v1/payments/${id}`);
const setBank = (mode) => http('PUT', `${API}/api/v1/simulation/bank`, { body: { mode } });

async function waitFor(label, probe, timeoutMs = TIMEOUT_MS, everyMs = 1000) {
  const deadline = Date.now() + timeoutMs;
  let last;
  while (Date.now() < deadline) {
    last = await probe();
    if (last.ok) return last.value;
    await sleep(everyMs);
  }
  throw new Error(`timeout waiting for ${label}${last?.detail ? ` (last: ${last.detail})` : ''}`);
}

const waitStatus = (id, status, timeoutMs) =>
  waitFor(`${id} -> ${status}`, async () => {
    const r = await getPayment(id);
    return { ok: r.json?.status === status, value: r.json, detail: r.json?.status };
  }, timeoutMs);

function expect(condition, message) {
  if (!condition) throw new Error(message);
}

async function step(id, title, fn, { optional = false } = {}) {
  const started = Date.now();
  process.stdout.write(`  ${id}  ${title} ... `);
  try {
    const note = await fn();
    const ms = Date.now() - started;
    results.push({ id, title, outcome: 'PASS', note, ms });
    console.log(`PASS (${ms} ms)${note ? ` — ${note}` : ''}`);
  } catch (e) {
    const unreachable = e.cause?.code === 'ECONNREFUSED' || /fetch failed/.test(e.message);
    const outcome = optional && unreachable && !STRICT_OBSERVABILITY ? 'SKIP' : 'FAIL';
    results.push({ id, title, outcome, note: e.message, ms: Date.now() - started });
    console.log(`${outcome} — ${e.message}`);
  }
}

console.log(`\nPayGate E2E smoke test · run ${run}\n  API ${API}\n`);

await step('E2E-01', 'API is ready (actuator readiness)', async () => {
  const r = await http('GET', `${API}/actuator/health/readiness`);
  expect(r.status === 200 && r.json?.status === 'UP', `readiness ${r.status} ${r.text}`);
  await setBank('HEALTHY');
});

await step('E2E-02', 'POST payment returns 202 with trace id and Kafka offset', async () => {
  const key = `e2e-${run}-happy`;
  const r = await createPayment(key, { paymentId: `pay_${run}_happy`, amount: 249.9, currency: 'BRL' });
  expect(r.status === 202, `expected 202, got ${r.status} ${r.text}`);
  expect(r.json.status === 'PROCESSING', `status ${r.json.status}`);
  expect(r.headers.get('x-trace-id') === r.json.traceId, 'X-Trace-Id header differs from body traceId');
  expect(Number.isInteger(r.json.kafkaOffset), 'kafkaOffset missing');
  Object.assign(context, { key, paymentId: r.json.paymentId, traceId: r.json.traceId });
  return `trace ${r.json.traceId}, offset ${r.json.kafkaOffset}`;
});

await step('E2E-03', 'Payment reaches SETTLED asynchronously (Kafka authorize -> settle)', async () => {
  const p = await waitStatus(context.paymentId, 'SETTLED', 30_000);
  expect(/^AUTH-\d{6}$/.test(p.authorizationCode), `authorizationCode ${p.authorizationCode}`);
  return p.authorizationCode;
});

await step('E2E-04', 'Same Idempotency-Key replays: 200, Idempotent-Replayed, same payment', async () => {
  const r = await createPayment(context.key, { paymentId: context.paymentId, amount: 249.9, currency: 'BRL' });
  expect(r.status === 200, `expected 200, got ${r.status}`);
  expect(r.headers.get('idempotent-replayed') === 'true', 'missing Idempotent-Replayed header');
  expect(r.json.paymentId === context.paymentId && r.json.status === 'SETTLED', JSON.stringify(r.json));
});

await step('E2E-05', 'Same key with a different amount is refused (409)', async () => {
  const r = await createPayment(context.key, { paymentId: context.paymentId, amount: 1, currency: 'BRL' });
  expect(r.status === 409, `expected 409, got ${r.status}`);
});

await step('E2E-06', 'Invalid request is rejected with field errors (400)', async () => {
  const r = await createPayment(`e2e-${run}-bad`, { amount: -5, currency: 'REAL' });
  expect(r.status === 400 && r.json?.errors?.amount && r.json?.errors?.currency, `${r.status} ${r.text}`);
});

await step('E2E-07', 'Amount above bank limit ends REJECTED (LIMIT_EXCEEDED)', async () => {
  const r = await createPayment(`e2e-${run}-big`, { amount: 25000, currency: 'BRL' });
  const p = await waitStatus(r.json.paymentId, 'REJECTED', 30_000);
  expect(p.failureReason === 'LIMIT_EXCEEDED', `failureReason ${p.failureReason}`);
});

await step('E2E-08', 'Bank outage: breaker OPENS, payments parked as PENDING_RETRY', async () => {
  await setBank('DOWN');
  const ids = [];
  for (const [i, amount] of [10, 20, 30].entries()) {
    const r = await createPayment(`e2e-${run}-outage-${i}`, { amount, currency: 'BRL' });
    expect(r.status === 202, `create ${r.status}`);
    ids.push(r.json.paymentId);
  }
  for (const id of ids) await waitStatus(id, 'PENDING_RETRY', 30_000);
  const sim = await http('GET', `${API}/api/v1/simulation/bank`);
  expect(['OPEN', 'HALF_OPEN'].includes(sim.json.circuitBreakerState), `breaker ${sim.json.circuitBreakerState}`);
  context.outageIds = ids;
  return `breaker ${sim.json.circuitBreakerState}, ${ids.length} parked`;
});

await step('E2E-09', 'Bank back: recovery job settles every parked payment, breaker CLOSED', async () => {
  await setBank('HEALTHY');
  expect(context.outageIds?.length, 'no parked payments from E2E-08');
  console.log('\n           (waiting for breaker half-open + recovery job; ~30-60 s) ');
  process.stdout.write('           ... ');
  for (const id of context.outageIds) await waitStatus(id, 'SETTLED', TIMEOUT_MS);
  const sim = await waitFor('breaker CLOSED', async () => {
    const s = await http('GET', `${API}/api/v1/simulation/bank`);
    return { ok: s.json.circuitBreakerState === 'CLOSED', value: s.json, detail: s.json.circuitBreakerState };
  }, 30_000);
  return `all settled, breaker ${sim.circuitBreakerState}`;
});

await step('E2E-10', 'Actuator exposes PayGate metrics for Prometheus', async () => {
  const r = await http('GET', `${API}/actuator/prometheus`);
  for (const series of ['paygate_payment_events_total', 'paygate_payments_status_total', 'paygate_bank_calls_seconds',
    'resilience4j_circuitbreaker_state', 'paygate_idempotency_replays_total']) {
    expect(r.text.includes(series), `missing ${series}`);
  }
});

await step('E2E-11', 'Prometheus scrapes the API and answers a query', async () => {
  const targets = await http('GET', `${PROMETHEUS}/api/v1/targets`);
  const api = targets.json.data.activeTargets.find((t) => t.labels.job === 'paygate-api');
  expect(api?.health === 'up', `target health ${api?.health}`);
  const value = await waitFor('settled series in Prometheus', async () => {
    const q = await http('GET', `${PROMETHEUS}/api/v1/query?query=${encodeURIComponent('sum(paygate_payments_status_total{status="SETTLED"})')}`);
    const v = Number(q.json?.data?.result?.[0]?.value?.[1] ?? 0);
    return { ok: v >= 1, value: v, detail: v };
  }, 30_000);
  return `SETTLED counter = ${value}`;
}, { optional: true });

await step('E2E-12', 'Grafana has the PayGate Overview dashboard provisioned', async () => {
  const r = await http('GET', `${GRAFANA}/api/dashboards/uid/paygate-overview`);
  expect(r.status === 200, `status ${r.status}`);
  return `${r.json.dashboard.panels.length} panels · ${GRAFANA}/d/paygate-overview`;
}, { optional: true });

await step('E2E-13', 'Zipkin shows one trace spanning HTTP -> Kafka -> consumers', async () => {
  const spans = await waitFor('trace in Zipkin', async () => {
    const r = await http('GET', `${ZIPKIN}/api/v2/trace/${context.traceId}`);
    const list = Array.isArray(r.json) ? r.json : [];
    return { ok: list.length >= 5, value: list, detail: `${list.length} spans` };
  }, 30_000);
  const kinds = new Set(spans.map((s) => s.kind).filter(Boolean));
  expect(kinds.has('SERVER') && kinds.has('PRODUCER') && kinds.has('CONSUMER'), `span kinds ${[...kinds]}`);
  return `${spans.length} spans · ${ZIPKIN}/zipkin/traces/${context.traceId}`;
}, { optional: true });

const count = (o) => results.filter((r) => r.outcome === o).length;
const skipped = count('SKIP') ? ` · ${count('SKIP')} skipped (observability tools not running)` : '';
console.log(`\n${count('PASS')} passed · ${count('FAIL')} failed${skipped}\n`);
process.exit(count('FAIL') > 0 ? 1 : 0);
