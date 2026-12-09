// Episode 1: start order workflows at a steady rate. A 202 means Temporal has recorded the start
// (WorkflowExecutionStarted is in the history); the order then runs on the worker. The teardown
// prints one order's history length and the cluster's shard for it.
//
//   k6 run load-tests/temporal/orders.js
import { check } from 'k6';
import { request, getJson, DURATION, SUMMARY } from './lib.js';

export const options = {
  scenarios: {
    shoppers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '100', 10), timeUnit: '1s',
                duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  // max>=0 only keeps the tagged series in the summary; checks rate==1 fails the run if any request failed.
  thresholds: { 'http_req_duration{name:order}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  return { run: `k6-${Date.now()}` };
}

export default function (data) {
  const orderId = `${data.run}-${__VU}-${__ITER}`;
  const res = request('POST', '/orders', JSON.stringify({ orderId, sku: 'SKU-1', amountCents: 4999 }), 'order');
  check(res, { 'started': (r) => r.status === 202 });
}

export function teardown(data) {
  const sample = getJson(`/workflows/order-${data.run}-1-0`);
  console.log(`workflow: sample=${JSON.stringify(sample)}`);
}
