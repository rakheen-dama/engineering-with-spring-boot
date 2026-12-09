// Episode 9, the write path: agents post batches of samples stamped now. The lesson's fleet sends 50,000 samples
// a second (100,000 servers x 5 metrics / 10 s); the default here is that rate: 100 batches/s of 500 samples.
//
//   k6 run -e STRATEGY=tiered load-tests/timescaledb/ingest.js
//   k6 run -e STRATEGY=tiered -e RATE=200 -e BATCH=500 load-tests/timescaledb/ingest.js
import http from 'k6/http';
import { check } from 'k6';
import { BASE, DURATION, STRATEGY, SUMMARY } from './lib.js';

const RATE = parseInt(__ENV.RATE || '100', 10);
const BATCH = parseInt(__ENV.BATCH || '500', 10);

export const options = {
  scenarios: {
    agents: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s',
              duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:ingest}': ['max>=0'] },
};

export default function () {
  const time = new Date().toISOString();
  const samples = [];
  for (let i = 0; i < BATCH; i++) {
    samples.push({ time, host: `agent-${__VU}-${i}`, usage: Math.round(Math.random() * 1000) / 10 });
  }
  const res = http.post(`${BASE}/monitoring/samples?strategy=${STRATEGY}`, JSON.stringify(samples),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'ingest' } });
  check(res, { 'stored': (r) => r.status === 200 && parseInt(r.body, 10) === BATCH });
}
