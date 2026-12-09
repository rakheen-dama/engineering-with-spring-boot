// Episode 7: a burst of requests, each holding its connection for a 100 ms query, against
// max_connections = 30. Counts the requests Postgres refused (the app answers 409 with sqlState 53300),
// apart from any other failure.
//
//   k6 run -e STRATEGY=connection-per-request load-tests/postgres/connections.js
//   k6 run -e STRATEGY=pooled                 load-tests/postgres/connections.js
//   k6 run -e STRATEGY=pgbouncer              load-tests/postgres/connections.js   (one instance, via PgBouncer)
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { get, DURATION, STRATEGY, SUMMARY } from './lib.js';

const refused = new Counter('refused');
const otherFailures = new Counter('other_failures');

export const options = {
  scenarios: {
    burst: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '150', 10), timeUnit: '1s',
             duration: DURATION, preAllocatedVUs: 100, maxVUs: 1000 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:query}': ['max>=0'] },
};

export default function () {
  const res = get(`/connections/slow-query?ms=100&strategy=${STRATEGY}`, 'query');
  if (check(res, { 'served': (r) => r.status === 200 })) return;
  const sqlState = res.status === 409 ? res.json('sqlState') : null;
  if (sqlState === '53300') refused.add(1); else otherFailures.add(1);
}
