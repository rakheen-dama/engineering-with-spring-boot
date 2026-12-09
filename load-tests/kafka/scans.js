// Episode 1: scans keyed three ways, at a steady rate. One shop sends 60% of the parcels.
// Teardown prints how the scans spread over the six partitions (end offsets from GET /scans/partitions).
//
//   k6 run -e STRATEGY=merchant-key load-tests/kafka/scans.js
//   k6 run -e STRATEGY=parcel-key   load-tests/kafka/scans.js
import { check } from 'k6';
import { post, getJson } from './lib.js';

const STRATEGY = __ENV.STRATEGY || 'parcel-key';
const RATE = parseInt(__ENV.RATE || '500', 10);
const DURATION = __ENV.DURATION || '30s';

export const options = {
  scenarios: {
    depot: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
             preAllocatedVUs: 100, maxVUs: 1000 },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:scan}': ['max>=0'] },
};

export function setup() {
  return getJson('/scans/partitions');
}

export default function () {
  const n = Math.floor(Math.random() * 1e9);
  const merchant = n % 10 < 6 ? 'megamart' : `shop-${n % 49}`;
  const res = post(`/scans?strategy=${STRATEGY}`,
    { parcelId: `parcel-${n}`, merchantId: merchant, status: 'PICKED_UP' }, 'scan');
  check(res, { 'stored': (r) => r.status === 200 });
}

export function teardown(before) {
  const after = getJson('/scans/partitions');
  const added = Object.keys(after).map((p) => after[p] - (before[p] || 0));
  const total = added.reduce((a, b) => a + b, 0);
  const busiest = Math.max(...added);
  console.log(`${STRATEGY}: scans=${total} per_partition=${JSON.stringify(added)} ` +
              `busiest_share=${(100 * busiest / total).toFixed(1)}%`);
}
