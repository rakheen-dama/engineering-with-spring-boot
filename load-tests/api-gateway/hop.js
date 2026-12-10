// The cost of the extra hop: the orders service called directly (STRATEGY=direct) or through the gateway
// (STRATEGY=gateway, route table `specific-first`). Same request, same rate.
//
//   k6 run -e STRATEGY=gateway load-tests/api-gateway/hop.js
import http from 'k6/http';
import { check } from 'k6';
import { GATEWAY, DURATION, STRATEGY, SUMMARY } from './lib.js';

const ORDERS = __ENV.ORDERS_URL || 'http://127.0.0.1:18101';   // the orders stand-in's bootRun port

export const options = {
  scenarios: {
    clients: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '500', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:order}': ['max>=0'], checks: ['rate==1'] },
};

export default function () {
  const url = STRATEGY === 'direct' ? `${ORDERS}/orders/42` : `${GATEWAY}/orders/42?strategy=specific-first`;
  const res = http.get(url, { tags: { name: 'order' } });
  check(res, { '200': (r) => r.status === 200 });
}
