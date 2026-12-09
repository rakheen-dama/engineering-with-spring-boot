// Episode 9: ride requests across one city at a steady rate. No driver answers in time (no candidates),
// so each ride settles as soon as its workflow has run its last activity. The teardown prints how many
// of the requested rides had settled when the requests stopped: one dispatcher per city works through
// them one at a time; one workflow per ride settles them side by side.
//
//   k6 run -e STRATEGY=dispatcher-singleton load-tests/temporal/rides.js
//   k6 run -e STRATEGY=ride-per-workflow    load-tests/temporal/rides.js
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { request, getJson, DURATION, STRATEGY, SUMMARY } from './lib.js';

const requested = new Counter('rides_requested');

export const options = {
  scenarios: {
    riders: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '50', 10), timeUnit: '1s',
              duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:ride}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  return { city: `k6-${STRATEGY}-${Date.now()}` };
}

export default function (data) {
  const ride = { rideId: `${data.city}-${__VU}-${__ITER}`, city: data.city, candidates: [], offerFor: 'PT10S' };
  const res = request('POST', `/rides?strategy=${STRATEGY}`, JSON.stringify(ride), 'ride');
  if (check(res, { 'requested': (r) => r.status === 202 })) requested.add(1);
}

export function teardown(data) {
  const settled = getJson(`/rides/settled?prefix=${data.city}-`).settled;
  const history = STRATEGY === 'dispatcher-singleton' ? getJson(`/workflows/dispatcher-${data.city}`).historyLength : 'per ride';
  console.log(`${STRATEGY}: settled_at_end=${settled} dispatcher_history=${history}`);
}
