// Episodes 8-10: many readers of the same catalog items. BYPASS=1 sends `Cache-Control: no-cache`, which
// makes `cache-public` go to the catalog service every time. TARGET=lb reads through nginx, which spreads
// the readers over two gateways (8080 and 8081): local-cache vs shared-cache vs coalesced.
// The teardown prints how many requests reached the catalog service.
//
//   k6 run -e STRATEGY=cache-public load-tests/api-gateway/cache.js
//   k6 run -e STRATEGY=local-cache -e TARGET=lb load-tests/api-gateway/cache.js
import http from 'k6/http';
import { check } from 'k6';
import { GATEWAY, LOAD_BALANCER, DURATION, STRATEGY, SUMMARY, backends, resetBackends } from './lib.js';

const ITEMS = parseInt(__ENV.ITEMS || '50', 10);
const BYPASS = __ENV.BYPASS === '1';
const BASE = __ENV.TARGET === 'lb' ? LOAD_BALANCER : GATEWAY;

export const options = {
  scenarios: {
    readers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '500', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:item}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  resetBackends();
  return { run: Date.now() };
}

export default function (data) {
  const item = Math.floor(Math.random() * ITEMS);
  const headers = BYPASS ? { 'Cache-Control': 'no-cache' } : {};
  const res = http.get(`${BASE}/catalog/items/${data.run}-${item}?strategy=${STRATEGY}`, { headers, tags: { name: 'item' } });
  check(res, { '200': (r) => r.status === 200 });
}

export function teardown() {
  console.log(`${STRATEGY}${BYPASS ? ' (no-cache)' : ''}${__ENV.TARGET === 'lb' ? ' (2 gateways)' : ''}: catalog received ${backends().catalog.received}`);
}
