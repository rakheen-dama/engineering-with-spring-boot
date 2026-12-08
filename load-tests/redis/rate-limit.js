// Episode 6: 20 clients, each sending far more than its limit (5 per second by default). Allowed per
// client per second should sit at the limit. fixed-naive allows far less: a client that keeps retrying
// keeps pushing its own window's end forward.
//
//   k6 run -e STRATEGY=fixed-naive load-tests/redis/rate-limit.js
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { request, DURATION, STRATEGY, SUMMARY } from './lib.js';

const CLIENTS = parseInt(__ENV.CLIENTS || '20', 10);
const allowed = new Counter('allowed');
const refused = new Counter('refused');

export const options = {
  scenarios: {
    clients: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '400', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 100, maxVUs: 1000 },
  },
  summaryTrendStats: SUMMARY,
  // max>=0 only keeps the tagged series in the summary; checks rate==1 fails the run if any request failed.
  thresholds: { 'http_req_duration{name:limited}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  return { run: Date.now() };
}

export default function (data) {
  const client = `k6-${data.run}-${Math.floor(Math.random() * CLIENTS)}`;
  const res = request('GET', `/limited?strategy=${STRATEGY}&client=${client}`, undefined, 'limited');
  check(res, { '200 or 429': (r) => r.status === 200 || r.status === 429 });
  if (res.status === 200) allowed.add(1); else if (res.status === 429) refused.add(1);
}
