// Phones saving half-hour runs (361 points) through the gateway, as fast as VUS of them can (closed model: each waits
// for its answers). MODE=per-point: the source's first design, a request per point. MODE=upload: one request of points
// and one to complete, as after a sync.
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const GATEWAY = __ENV.GATEWAY || 'http://127.0.0.1:8300';
const PER_POINT = __ENV.MODE === 'per-point';
const POINTS = 361;

const saved = new Counter('activities_saved');
const failed = new Counter('requests_failed');

export const options = {
  // Cut off at the end: a run by request per point takes seconds, and finishing it would count work past the 20 s.
  scenarios: { phones: { executor: 'constant-vus', vus: Number(__ENV.VUS || 1), duration: __ENV.DURATION || '20s',
    gracefulStop: '0s' } },
  summaryTrendStats: ['p(50)', 'p(99)'],
};

function send(method, path, body, expected) {
  const r = http.request(method, GATEWAY + path, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', 'X-Athlete-Id': path.split('/')[3] }, timeout: '30s',
    tags: { name: method },
  });
  if (r.status !== expected) {
    failed.add(1);
    console.error(`${method} answered ${r.status} ${r.error}`);
    return null;
  }
  return r;
}

const hex = (n, digits) => n.toString(16).padStart(digits, '0');
const random = digits => hex(Math.floor(Math.random() * 16 ** digits), digits);

function uuid7(ms) {
  const t = hex(ms, 12);
  return `${t.slice(0, 8)}-${t.slice(8)}-7${random(3)}-8${random(3)}-${random(6)}${random(6)}`;
}

export default function () {
  const athlete = `load-${(__VU - 1) % 64}`;
  const start = Date.now() - 3600_000 - Math.floor(Math.random() * 3600_000);
  const at = i => new Date(start + i * 5000).toISOString();
  const route = Array.from({ length: POINTS }, (_, i) => ({ lat: +(-33.9 + i * 0.00013).toFixed(6),
    lon: +(18.4 + Math.sin(i / 20) * 0.002).toFixed(6), at: at(i) }));
  const activities = `/v1/athletes/${athlete}/activities`;

  if (PER_POINT) {
    const created = send('POST', activities, { type: 'RUN', at: at(0) }, 201);
    if (!created) return;
    const id = created.json('activityId');
    for (const point of route) send('POST', `${activities}/${id}/points`, [point], 204);
    if (send('PATCH', `${activities}/${id}`, { state: 'COMPLETE', at: at(POINTS - 1) }, 200)) saved.add(1);
  } else {
    const id = uuid7(start);
    if (!send('PUT', `${activities}/${id}/points/0`, route, 204)) return;
    const states = [{ state: 'STARTED', at: at(0) }, { state: 'COMPLETE', at: at(POINTS - 1) }];
    if (send('PUT', `${activities}/${id}`, { type: 'RUN', states, points: POINTS }, 200)) saved.add(1);
  }
}
