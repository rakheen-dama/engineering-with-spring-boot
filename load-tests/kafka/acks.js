// Episode 4: the cost of acks=all. Each request waits for Kafka's acknowledgement.
//
//   k6 run -e STRATEGY=acks-1   load-tests/kafka/acks.js
//   k6 run -e STRATEGY=acks-all load-tests/kafka/acks.js
import { check } from 'k6';
import { post } from './lib.js';

const STRATEGY = __ENV.STRATEGY || 'acks-all';
const RATE = parseInt(__ENV.RATE || '500', 10);
const DURATION = __ENV.DURATION || '30s';

export const options = {
  scenarios: {
    writes: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
              preAllocatedVUs: 100, maxVUs: 1000 },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:write}': ['max>=0'] },
};

export default function () {
  const res = post(`/acks/scans?strategy=${STRATEGY}&parcelId=parcel-${Math.floor(Math.random() * 1e9)}`,
    undefined, 'write');
  check(res, { 'stored': (r) => r.status === 200 });
}
