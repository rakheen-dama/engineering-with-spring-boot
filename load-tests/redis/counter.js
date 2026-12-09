// Episode 1: many viewers of one product at once. Every 200 is a view the app counted; compare with
// what Redis holds at the end. get-set loses views; incr loses none.
//
//   k6 run -e STRATEGY=get-set load-tests/redis/counter.js
//   k6 run -e STRATEGY=incr    load-tests/redis/counter.js
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { request, getJson, DURATION, STRATEGY, SUMMARY } from './lib.js';

const sent = new Counter('views_sent');

export const options = {
  scenarios: {
    viewers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '2000', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 200, maxVUs: 2000 },
  },
  summaryTrendStats: SUMMARY,
  // max>=0 only keeps the tagged series in the summary; checks rate==1 fails the run if any request failed.
  thresholds: { 'http_req_duration{name:view}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  const id = `k6-${STRATEGY}-${Date.now()}`;
  request('PUT', `/products/${id}?name=k6&price=1`, undefined, 'setup');
  return { id };
}

export default function (data) {
  const res = request('POST', `/products/${data.id}/views?strategy=${STRATEGY}`, undefined, 'view');
  if (check(res, { 'counted': (r) => r.status === 200 })) sent.add(1);
}

export function teardown(data) {
  console.log(`${STRATEGY}: views_in_redis=${getJson(`/products/${data.id}`).views}`);
}
