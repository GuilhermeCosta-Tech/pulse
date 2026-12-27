// Load test: status page traffic while Pulse probes many monitors, checked against its own SLOs
// (docs/slo.md). Creates its monitors and deletes them afterwards. Never run it against production.
//
//   java load/StubTarget.java                              # something fast to probe
//   k6 run -e ADMIN_PASSWORD=... load/pulse.js             # Pulse on localhost:8080
//
// Options: BASE_URL, TARGET_URL, MONITORS (default 1000), RPS (default 200), DURATION (default 45s).
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import encoding from 'k6/encoding';
import { Gauge } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const TARGET_URL = __ENV.TARGET_URL || 'http://127.0.0.1:9099/';
const MONITORS = Number(__ENV.MONITORS || 1000);
const INTERVAL_SECONDS = 10; // the shortest interval Pulse allows
const ADMIN = {
  headers: {
    Authorization: `Basic ${encoding.b64encode(`admin:${__ENV.ADMIN_PASSWORD}`)}`,
    'Content-Type': 'application/json',
  },
  tags: { kind: 'admin' },
};

const probesPerSecond = new Gauge('pulse_probes_per_second');
const probesOnTime = new Gauge('pulse_probes_on_time_ratio');

export const options = {
  setupTimeout: '3m',
  teardownTimeout: '3m',
  scenarios: {
    visitors: {
      executor: 'constant-arrival-rate', // open model: slow responses do not reduce the load
      rate: Number(__ENV.RPS || 200),
      timeUnit: '1s',
      duration: __ENV.DURATION || '45s',
      preAllocatedVUs: 50,
      maxVUs: 500,
    },
  },
  thresholds: {
    'http_req_failed{kind:page}': ['rate<0.001'],
    'http_req_duration{kind:page}': ['p(95)<250'],
    pulse_probes_on_time_ratio: ['value>=0.999'],
    pulse_probes_per_second: [`value>=${(0.9 * MONITORS) / INTERVAL_SECONDS}`],
  },
};

export function setup() {
  if (!__ENV.ADMIN_PASSWORD) fail('ADMIN_PASSWORD is required');
  const ids = [];
  for (let from = 0; from < MONITORS; from += 10) { // small batches: every request hashes the password
    const requests = [];
    for (let i = from; i < Math.min(from + 10, MONITORS); i += 1) {
      const body = JSON.stringify({
        name: `load ${i}`, url: TARGET_URL, intervalSeconds: INTERVAL_SECONDS, timeoutMs: 2000,
      });
      requests.push(['POST', `${BASE_URL}/api/monitors`, body, ADMIN]);
    }
    for (const response of http.batch(requests)) {
      if (response.status !== 201) fail(`could not create a monitor: ${response.status} ${response.body}`);
      ids.push(response.json('id'));
    }
  }
  sleep(5); // let the creation burst drain before measuring
  return { ids, startedAt: Date.now(), before: scheduleLag() };
}

export default function visit() {
  const path = Math.random() < 0.5 ? '/' : '/api/status';
  const response = http.get(`${BASE_URL}${path}`, {
    headers: { 'Accept-Encoding': 'gzip' }, // like every browser
    tags: { kind: 'page' },
  });
  check(response, { 'status is 200': (r) => r.status === 200 });
}

export function teardown({ ids, startedAt, before }) {
  const after = scheduleLag();
  const probes = after.total - before.total;
  probesPerSecond.add(probes / ((Date.now() - startedAt) / 1000));
  probesOnTime.add(probes > 0 ? (after.onTime - before.onTime) / probes : 0);
  for (let from = 0; from < ids.length; from += 10) {
    http.batch(ids.slice(from, from + 10).map((id) => ['DELETE', `${BASE_URL}/api/monitors/${id}`, null, ADMIN]));
  }
}

// Probes started in total and within the 5 s objective. Only meaningful against a single instance.
function scheduleLag() {
  const metrics = http.get(`${BASE_URL}/actuator/prometheus`, ADMIN).body;
  const value = (pattern) => Number((metrics.match(pattern) || [])[1] || 0);
  return {
    total: value(/^pulse_probe_schedule_lag_seconds_count\{[^}]*\} (\S+)/m),
    onTime: value(/^pulse_probe_schedule_lag_seconds_bucket\{[^}]*le="5\.0"[^}]*\} (\S+)/m),
  };
}
