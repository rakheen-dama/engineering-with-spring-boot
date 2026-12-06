// k6 load test: place orders and time how long each takes to finish.
//
//   ./gradlew :engineering-patterns:multi-step-processes:bootRun     (in another terminal)
//   k6 run -e STRATEGY=saga load-tests/multi-step-processes/place-orders.js
//   k6 run -e STRATEGY=temporal -e ORDERS=2000 -e VUS=50 load-tests/multi-step-processes/place-orders.js
//
// Or let the harness run every strategy: load-tests/multi-step-processes/measure.sh
//
// Strategies: naive, checkpointed, idempotent, saga, choreography, choreography-cdc,
// choreography-dual-write, temporal, dbos.
//
// What it records:
//   http_req_duration{name:place}  how long POST /orders takes (naive, idempotent and saga finish
//                                  inside the request; choreography, temporal and dbos only start)
//   order_completion_ms            from POST until GET /orders/{id} says COMPLETED
//   orders_completed / orders_not_completed (ended COMPENSATED, FAILED, ...) /
//   orders_unfinished (still running after WAIT_SECONDS) / orders_rejected (POST failed)
//
// Every run uses its own SKU, so `GET /audit?sku=<sku>` reports just that run.
// SUMMARY=<file> writes the numbers as JSON (the harness uses it).

import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const STRATEGY = __ENV.STRATEGY || 'saga';
const ORDERS = parseInt(__ENV.ORDERS || '1000', 10);
const VUS = parseInt(__ENV.VUS || '50', 10);
const WAIT_SECONDS = parseInt(__ENV.WAIT_SECONDS || '60', 10);

const completion = new Trend('order_completion_ms', true);
const completed = new Counter('orders_completed');
const notCompleted = new Counter('orders_not_completed');
const unfinished = new Counter('orders_unfinished');
const rejected = new Counter('orders_rejected');

export const options = {
  scenarios: {
    shoppers: {
      executor: 'shared-iterations',
      vus: VUS,
      iterations: ORDERS,
      maxDuration: '15m',
    },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  // A threshold that always passes: it makes k6 report the place-only sub-metric.
  thresholds: { 'http_req_duration{name:place}': ['max>=0'] },
};

const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

// Runs once; every VU gets its return value. (Init code runs once per VU, so a SKU
// made there with Date.now() would differ between VUs.)
export function setup() {
  const sku = __ENV.SKU || `k6-${STRATEGY}-${Date.now()}`;
  const res = http.put(`${BASE_URL}/stock/${sku}`, JSON.stringify({ available: ORDERS * 10 }), JSON_HEADERS);
  if (res.status !== 200) {
    throw new Error(`could not create stock: ${res.status}`);
  }
  console.log(`sku=${sku}`);
  return { sku };
}

export default function ({ sku }) {
  const started = Date.now();
  const placed = http.post(
    `${BASE_URL}/orders?strategy=${STRATEGY}`,
    JSON.stringify({ sku, quantity: 1, amountCents: 4999 }),
    { ...JSON_HEADERS, tags: { name: 'place' } },
  );
  if (placed.status !== 202) {
    rejected.add(1);
    return;
  }
  const id = placed.json('id');

  while (Date.now() - started < WAIT_SECONDS * 1000) {
    const order = http.get(`${BASE_URL}/orders/${id}`, { tags: { name: 'poll' } });
    if (order.status === 200) {
      const status = order.json('status');
      if (status === 'COMPLETED') {
        completion.add(Date.now() - started);
        completed.add(1);
        return;
      }
      if (status !== 'IN_PROGRESS' && status !== 'AWAITING_PICK' && status !== 'COMPENSATING') {
        notCompleted.add(1);
        return;
      }
    }
    sleep(0.05);   // also rides out the app being down for a while (chaos runs)
  }
  unfinished.add(1);
}

export function handleSummary(data) {
  const m = data.metrics;
  const value = (name, stat) => (m[name] ? m[name].values[stat] : 0);
  const seconds = data.state.testRunDurationMs / 1000;
  const result = {
    strategy: STRATEGY,
    sku: data.setup_data ? data.setup_data.sku : null,
    orders: ORDERS,
    vus: VUS,
    seconds,
    placeP99Ms: value('http_req_duration{name:place}', 'p(99)'),
    completionP50Ms: value('order_completion_ms', 'med'),
    completionP99Ms: value('order_completion_ms', 'p(99)'),
    completed: value('orders_completed', 'count'),
    completedPerSecond: value('orders_completed', 'count') / seconds,
    notCompleted: value('orders_not_completed', 'count'),
    unfinished: value('orders_unfinished', 'count'),
    rejected: value('orders_rejected', 'count'),
  };
  const out = { stdout: JSON.stringify(result) + '\n' };
  if (__ENV.SUMMARY) {
    out[__ENV.SUMMARY] = JSON.stringify(result, null, 2);
  }
  return out;
}
