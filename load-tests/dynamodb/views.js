// Episode 7: RATE views per second of one video. Each response names the partition key the write landed on
// and the write units it cost; they go into the `write_units` counter tagged with that key. measure.sh reads
// k6's JSON output and reports the most write units any one key took in any one second (the per-partition
// limit is 1,000 per second; DynamoDB Local does not enforce it).
//
//   k6 run -e STRATEGY=single-counter --out json=views.ndjson load-tests/dynamodb/views.js
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { DURATION, STRATEGY, SUMMARY, postJson, get } from './lib.js';

const writeUnits = new Counter('write_units');

export const options = {
  scenarios: {
    viewers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '2000', 10), timeUnit: '1s',
               duration: DURATION, gracefulStop: '0s', preAllocatedVUs: 200, maxVUs: 2000 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:view}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  return { video: `k6-video-${STRATEGY}-${Date.now()}` };
}

export default function (data) {
  const res = postJson(`/videos/${data.video}/views?strategy=${STRATEGY}`, {}, 'view');
  check(res, { 'counted': (r) => r.status === 200 });
  if (res.status === 200) {
    const counted = res.json();
    writeUnits.add(counted.capacity, { pk: counted.partitionKey });
  }
}

export function teardown(data) {
  console.log(`${STRATEGY}: views_counted=${get(`/videos/${data.video}/views?strategy=${STRATEGY}`, 'count').body}`);
}
