// Episode 4: find one request by its id in a day of columnstore chunks.
//
//   k6 run -e STRATEGY=no-bloom load-tests/timescaledb/lookups.js
//   k6 run -e STRATEGY=bloom    load-tests/timescaledb/lookups.js
import http from 'k6/http';
import { check } from 'k6';
import { BASE, get, DURATION, STRATEGY, SUMMARY, prepared } from './lib.js';

export const options = {
  setupTimeout: '2m',
  scenarios: {
    lookups: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '100', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:lookup}': ['max>=0'] },
};

/** Two sealed days of 6 hosts, then 200 request ids from the second day. */
export function setup() {
  prepared(http.put(`${BASE}/requests/reset`, null, { timeout: '2m' }), 'requests reset (load + columnstore)');
  const ids = [];
  for (let i = 0; i < 200; i++) {
    const at = new Date(Date.UTC(2026, 0, 9) + Math.floor(Math.random() * 8640) * 10000).toISOString();
    ids.push(prepared(http.get(`${BASE}/requests/id?host=${1 + (i % 6)}&at=${at}`), 'request id lookup').body);
  }
  return { ids };
}

export default function (data) {
  const id = data.ids[Math.floor(Math.random() * data.ids.length)];
  const res = get(`/requests/${id}?strategy=${STRATEGY}&from=2026-01-09T00:00:00Z&to=2026-01-10T00:00:00Z`, 'lookup');
  check(res, { 'found': (r) => r.status === 200 && r.json().length === 1 });
}
