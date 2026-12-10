// Episode 5: 20 clients behind nginx, two gateway instances (8080 and 8081), each client far over its
// limit (5 per minute). Allowed requests per client should match the limit (plus the refill over the run).
// local-bucket lets each client through roughly once per gateway instance.
//
//   k6 run -e STRATEGY=redis-per-client load-tests/api-gateway/rate-limit.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { LOAD_BALANCER, DURATION, STRATEGY, SUMMARY, backends, resetBackends } from './lib.js';

const CLIENTS = parseInt(__ENV.CLIENTS || '20', 10);
const allowed = new Counter('allowed');
const refused = new Counter('refused');

export const options = {
  scenarios: {
    clients: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '200', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:limited}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  resetBackends();
  return { run: Date.now() };
}

export default function (data) {
  const client = `k6-${data.run}-${Math.floor(Math.random() * CLIENTS)}`;
  const res = http.get(`${LOAD_BALANCER}/orders/42?strategy=${STRATEGY}`,
    { headers: { 'X-Api-Key': client }, tags: { name: 'limited' } });
  check(res, { '200 or 429': (r) => r.status === 200 || r.status === 429 });
  if (res.status === 200) allowed.add(1); else if (res.status === 429) refused.add(1);
}

export function teardown() {
  const received = backends().orders.received;
  console.log(`${STRATEGY}: orders received ${received}, ${(received / CLIENTS).toFixed(1)} per client`);
}
