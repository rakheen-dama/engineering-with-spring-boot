// Episode 9, the write path: agents post batches of samples stamped now. The lesson's fleet is 100,000 servers x 5
// metrics, each reporting every 10 s: 500,000 series and 50,000 samples a second. The default here is that fleet.
// Each batch is the next 500 series in turn, so every series reports once per 1,000 batches: every 10 s at 100
// batches/s. The series count stays bounded (episode 3: an unbounded tag would make one-row batches).
//
//   k6 run -e STRATEGY=tiered load-tests/timescaledb/ingest.js
//   k6 run -e STRATEGY=tiered -e RATE=200 -e BATCH=500 -e SERIES=500000 load-tests/timescaledb/ingest.js
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { BASE, DURATION, STRATEGY, SUMMARY } from './lib.js';

const RATE = parseInt(__ENV.RATE || '100', 10);
const BATCH = parseInt(__ENV.BATCH || '500', 10);
const SERIES = parseInt(__ENV.SERIES || '500000', 10);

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
  const first = (exec.scenario.iterationInTest * BATCH) % SERIES;
  const samples = [];
  for (let i = 0; i < BATCH; i++) {
    const series = (first + i) % SERIES;
    // One server's one metric: server-000123/m2. The host column holds the series, as in episode 1's model.
    const host = `server-${String(Math.floor(series / 5)).padStart(6, '0')}/m${series % 5}`;
    samples.push({ time, host, usage: Math.round(Math.random() * 1000) / 10 });
  }
  const res = http.post(`${BASE}/monitoring/samples?strategy=${STRATEGY}`, JSON.stringify(samples),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'ingest' } });
  check(res, { 'stored': (r) => r.status === 200 && parseInt(r.body, 10) === BATCH });
}
