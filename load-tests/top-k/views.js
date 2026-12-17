// Players reporting views through the gateway: RATE requests a second, each a batch of BATCH views (players batch
// their beacons), of VIDEOS videos chosen by popularity (Zipf, exponent SKEW), viewed "now". Used by measure.py;
// on its own:
//   k6 run -e RATE=20 -e BATCH=100 -e DURATION=20s load-tests/top-k/views.js
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE || 'http://localhost:8900';
const BATCH = parseInt(__ENV.BATCH || '100');
const VIDEOS = parseInt(__ENV.VIDEOS || '10000');
const SKEW = parseFloat(__ENV.SKEW || '1.0');

export const options = {
  scenarios: {
    players: {
      executor: 'constant-arrival-rate',
      rate: parseInt(__ENV.RATE || '20'),
      timeUnit: '1s',
      duration: __ENV.DURATION || '20s',
      preAllocatedVUs: 50,
      maxVUs: 200,
    },
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(99)', 'max'],
};

// Cumulative Zipf weights, built once per VU.
const cumulative = [];
let total = 0;
for (let i = 1; i <= VIDEOS; i++) {
  total += 1 / Math.pow(i, SKEW);
  cumulative.push(total);
}

function video() {
  const u = Math.random() * total;
  let lo = 0, hi = cumulative.length - 1;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (cumulative[mid] < u) lo = mid + 1; else hi = mid;
  }
  return `bench-${lo + 1}`;
}

export default function () {
  const views = [];
  for (let i = 0; i < BATCH; i++) {
    views.push({ videoId: video(), viewerId: `u-${Math.floor(Math.random() * 1e6)}` });
  }
  // view-ingest requires an Idempotency-Key: a new one per request (k6 never resends a request).
  const key = `k6-${__VU}-${__ITER}-${Math.random().toString(36).slice(2, 10)}`;
  const res = http.post(`${BASE}/v1/views`, JSON.stringify(views),
    { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key } });
  check(res, { 'status 202': (r) => r.status === 202 });
}

// measure.py reads the whole summary from SUMMARY; run on its own, the main numbers go to the terminal.
export function handleSummary(data) {
  if (__ENV.SUMMARY) {
    return { [__ENV.SUMMARY]: JSON.stringify(data) };
  }
  const m = data.metrics, d = m.http_req_duration.values;
  return {
    stdout: `requests ${m.http_reqs.values.count} (${m.http_reqs.values.rate.toFixed(0)}/s), `
      + `failed ${m.http_req_failed.values.passes}, p50 ${d['p(50)'].toFixed(1)} ms, p99 ${d['p(99)'].toFixed(1)} ms\n`,
  };
}
