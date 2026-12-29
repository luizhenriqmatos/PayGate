import './styles.css';

const revealItems = document.querySelectorAll('.reveal');

if ('IntersectionObserver' in window) {
  const observer = new IntersectionObserver((entries, instance) => {
    entries.forEach((entry) => {
      if (entry.isIntersecting) {
        entry.target.classList.add('is-visible');
        instance.unobserve(entry.target);
      }
    });
  }, { threshold: 0.12, rootMargin: '0px 0px -30px 0px' });

  revealItems.forEach((item) => observer.observe(item));
} else {
  revealItems.forEach((item) => item.classList.add('is-visible'));
}

const localLinks = document.querySelectorAll('.local-nav a');
localLinks.forEach((link) => {
  link.addEventListener('click', () => {
    localLinks.forEach((item) => item.classList.remove('active'));
    link.classList.add('active');
  });
});

const trace = document.querySelector('.spark-line');
if (trace) {
  const length = trace.getTotalLength();
  trace.style.strokeDasharray = `${length}`;
  trace.style.strokeDashoffset = `${length}`;
  requestAnimationFrame(() => {
    trace.style.transition = 'stroke-dashoffset 1.8s cubic-bezier(.2,.75,.35,1)';
    trace.style.strokeDashoffset = '0';
  });
}


const signalsSection = document.querySelector('.signals');
if (signalsSection) {
  signalsSection.insertAdjacentHTML('beforebegin', `
    <section class="simulator-section section-carbon shell section-space reveal" id="simulator" aria-labelledby="simulator-title">
      <div class="section-kicker"><span>07</span><span class="kicker-rule"></span><span>Kafka transaction lab</span></div>
      <div class="simulator-heading">
        <div><h2 id="simulator-title">Watch one payment<br /><span>move safely.</span></h2><p>Uma simulação visual do caminho assíncrono: request recebido, evento publicado, autorização confirmada e settlement idempotente.</p></div>
        <div class="simulator-badge"><span class="pulse-dot"></span><span>LOCAL EVENT LOOP</span><b>Browser only</b></div>
      </div>
      <div class="simulator-grid">
        <form class="transaction-form black-tile" id="transaction-form">
          <div class="tile-index">TRANSACTION INPUT</div>
          <label for="payment-amount">Amount <span>BRL</span></label>
          <div class="amount-input"><span>R$</span><input id="payment-amount" name="amount" type="number" value="249.90" min="1" step="0.01" required /></div>
          <label for="payment-id">Idempotency key</label>
          <input class="text-input" id="payment-id" name="paymentId" value="pay_7f3a2c91c" required />
          <button class="button-primary simulate-button" type="submit"><span class="button-label">Simulate transaction</span><span aria-hidden="true">↗</span></button>
          <div class="form-note"><span class="status-dot"></span> No real payment is sent. This is a frontend simulation.</div>
        </form>
        <div class="event-stream black-tile" aria-live="polite">
          <div class="stream-head"><div><span class="tile-index">EVENT STREAM</span><h3 id="stream-status">Ready to simulate</h3></div><span class="stream-offset">offset <b id="stream-offset">#demo</b></span></div>
          <div class="event-list" id="event-list">
            <div class="event-row is-active"><span class="event-index">01</span><span class="event-dot"></span><div><strong>PaymentRequested</strong><small>inbound.port / received</small></div><time>ready</time></div>
            <div class="event-row"><span class="event-index">02</span><span class="event-dot"></span><div><strong>PaymentAuthorized</strong><small>payment.topic / waiting</small></div><time>—</time></div>
            <div class="event-row"><span class="event-index">03</span><span class="event-dot"></span><div><strong>PaymentSettled</strong><small>settlement.adapter / waiting</small></div><time>—</time></div>
          </div>
          <div class="stream-foot"><span>trace_id <b id="trace-id">demo_trace</b></span><span class="green-text" id="stream-result">SIMULATION</span></div>
        </div>
      </div>
    </section>
  `);

  const form = document.querySelector('#transaction-form');
  const list = document.querySelector('#event-list');
  const status = document.querySelector('#stream-status');
  const offset = document.querySelector('#stream-offset');
  const traceId = document.querySelector('#trace-id');
  const result = document.querySelector('#stream-result');
  const buttonLabel = document.querySelector('.button-label');
  const rows = [...document.querySelectorAll('.event-row')];

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const amount = Number(document.querySelector('#payment-amount').value || 0).toFixed(2);
    const key = document.querySelector('#payment-id').value.trim() || 'pay_demo';
    const shortId = key.replace(/[^a-z0-9]/gi, '').slice(-8).padStart(8, '0');
    form.classList.add('is-running');
    buttonLabel.textContent = 'Simulating event';
    status.textContent = `Authorizing R$ ${amount}`;
    result.textContent = 'PROCESSING';
    result.classList.remove('green-text');
    traceId.textContent = `pg_${shortId}`;
    offset.textContent = '#demo';
    rows.forEach((row, index) => {
      row.classList.toggle('is-active', index === 0);
      row.classList.remove('is-complete');
      row.querySelector('small').textContent = ['inbound.port / received', 'payment.topic / waiting', 'settlement.adapter / waiting'][index];
      row.querySelector('time').textContent = index === 0 ? 'now' : '—';
    });

    const stages = [
      { delay: 520, index: 0, title: 'PaymentRequested', detail: 'inbound.port / committed', time: 'stage 1' },
      { delay: 1060, index: 1, title: 'PaymentAuthorized', detail: 'payment.topic / committed', time: 'stage 2' },
      { delay: 1640, index: 2, title: 'PaymentSettled', detail: 'settlement.adapter / idempotent', time: 'stage 3' }
    ];
    for (const stage of stages) {
      await new Promise((resolve) => setTimeout(resolve, stage.delay));
      rows.forEach((row, index) => {
        row.classList.toggle('is-active', index === stage.index);
        row.classList.toggle('is-complete', index < stage.index);
      });
      rows[stage.index].querySelector('small').textContent = stage.detail;
      rows[stage.index].querySelector('time').textContent = stage.time;
      status.textContent = stage.title;
    }
    form.classList.remove('is-running');
    buttonLabel.textContent = 'Simulate again';
    status.textContent = 'Visual flow complete';
    result.textContent = 'SIMULATED SETTLEMENT';
    result.classList.add('green-text');
  });
}


if (signalsSection) {
  signalsSection.insertAdjacentHTML('beforebegin', `
    <section class="telemetry-section section-black shell section-space reveal" id="telemetry" aria-labelledby="telemetry-title">
      <div class="section-kicker"><span>08</span><span class="kicker-rule"></span><span>Prometheus / Grafana telemetry</span></div>
      <div class="telemetry-heading"><div><h2 id="telemetry-title">See the system<br /><span>before it speaks.</span></h2><p>Gráficos de demonstração modelados sobre as séries que a API expõe em <code>/actuator/prometheus</code> e que o Grafana consolida no dashboard PayGate.</p></div><div class="telemetry-source"><span class="pulse-dot"></span><strong>DEMO TELEMETRY</strong><small>Illustrative charts; not measured</small><a href="http://localhost:8080/actuator/prometheus" target="_blank" rel="noreferrer">Open Prometheus endpoint ↗</a></div></div>
      <div class="telemetry-grid">
        <div class="metric-chart black-tile">
          <div class="chart-top"><div><span class="tile-index">SERIES / PAYGATE</span><h3 id="chart-title">Latency p95</h3></div><div class="chart-value"><strong id="chart-value">—</strong><span id="chart-unit"></span><small id="chart-delta">Illustration only</small></div></div>
          <div class="metric-tabs" role="tablist" aria-label="Métrica de observabilidade"><button class="metric-tab is-active" data-metric="latency" type="button">Latency</button><button class="metric-tab" data-metric="errors" type="button">Errors</button><button class="metric-tab" data-metric="throughput" type="button">Throughput</button></div>
          <div class="chart-canvas"><svg viewBox="0 0 760 240" role="img" aria-label="Gráfico de métrica PayGate"><g class="chart-grid"><line x1="0" y1="30" x2="760" y2="30"></line><line x1="0" y1="90" x2="760" y2="90"></line><line x1="0" y1="150" x2="760" y2="150"></line><line x1="0" y1="210" x2="760" y2="210"></line></g><polyline id="metric-line" points="0,114 95,102 190,120 285,92 380,99 475,74 570,84 665,59 760,67"></polyline><g id="metric-points"></g></svg><div class="chart-x"><span>00:00</span><span>06:00</span><span>12:00</span><span>18:00</span><span>NOW</span></div></div>
          <div class="chart-footer"><span>source <b>paygate_http_server_requests</b></span><span>Grafana <b>/d/paygate-overview</b></span></div>
        </div>
        <div class="telemetry-side"><div class="telemetry-stat"><span class="tile-index">PROMETHEUS</span><strong>15s</strong><p>scrape interval</p><code>job: paygate-api</code></div><div class="telemetry-stat"><span class="tile-index">GRAFANA</span><strong>Demo</strong><p>dashboard configuration included</p><code>dashboard: paygate-overview</code></div><div class="telemetry-stat telemetry-status"><span class="status-dot"></span><div><strong>Trace-linked</strong><p>In a local stack, trace identifiers can help correlate events. This illustration does not show live traces.</p></div></div></div>
      </div>
    </section>
  `);

  const metricData = {
    latency: { title: 'Latency p95', value: '—', unit: '', delta: 'Illustration only', points: [114, 102, 120, 92, 99, 74, 84, 59, 67] },
    errors: { title: 'Error rate', value: '—', unit: '', delta: 'Illustration only', points: [165, 172, 158, 180, 151, 160, 144, 153, 137] },
    throughput: { title: 'Event throughput', value: '—', unit: '', delta: 'Illustration only', points: [182, 152, 169, 124, 139, 96, 112, 78, 56] }
  };
  const line = document.querySelector('#metric-line');
  const title = document.querySelector('#chart-title');
  const value = document.querySelector('#chart-value');
  const unit = document.querySelector('#chart-unit');
  const delta = document.querySelector('#chart-delta');
  const pointLayer = document.querySelector('#metric-points');
  const tabs = document.querySelectorAll('.metric-tab');
  const updateChart = (metric) => {
    const config = metricData[metric];
    const points = config.points.map((y, index) => `${index * 95},${y}`).join(' ');
    line.setAttribute('points', points);
    pointLayer.innerHTML = config.points.map((y, index) => `<circle cx="${index * 95}" cy="${y}" r="4"></circle>`).join('');
    title.textContent = config.title;
    value.textContent = config.value;
    unit.textContent = config.unit;
    delta.textContent = config.delta;
    tabs.forEach((tab) => tab.classList.toggle('is-active', tab.dataset.metric === metric));
  };
  tabs.forEach((tab) => tab.addEventListener('click', () => updateChart(tab.dataset.metric)));
}
