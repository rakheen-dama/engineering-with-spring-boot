// Episode 10: everyone reads product 42 from the three-node cluster. The teardown prints each node's
// GET calls (INFO commandstats on each primary): hot-single puts them all on one node.
//
//   k6 run -e STRATEGY=hot-single load-tests/redis/hot-key.js
//   k6 run -e STRATEGY=hot-copies load-tests/redis/hot-key.js
import { check } from 'k6';
import { request, getJson, DURATION, STRATEGY, SUMMARY } from './lib.js';

export const options = {
  scenarios: {
    readers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '2000', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 200, maxVUs: 2000 },
  },
  summaryTrendStats: SUMMARY,
  // max>=0 only keeps the tagged series in the summary; checks rate==1 fails the run if any request failed.
  thresholds: { 'http_req_duration{name:read}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  request('PUT', `/cluster/products/42?strategy=${STRATEGY}`, '{"name":"Lamp"}', 'setup');
  request('DELETE', '/cluster/stats', undefined, 'setup');
}

export default function () {
  const res = request('GET', `/cluster/products/42?strategy=${STRATEGY}`, undefined, 'read');
  check(res, { 'found': (r) => r.status === 200 && r.body.length > 0 });
}

export function teardown() {
  console.log(`${STRATEGY}: gets_per_node=${JSON.stringify(getJson('/cluster/gets'))}`);
}
