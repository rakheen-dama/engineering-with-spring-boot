// Episode 7: one consumer works through a queue. setup() enqueues JOBS jobs; then one VU takes them one by
// one, and each take is tagged with how many jobs were already taken (in thousands), so measure.sh can show the
// take latency as tombstones pile up behind the head of the queue.
//
//   k6 run -e STRATEGY=cursor -e JOBS=5000 load-tests/cassandra/jobs.js
import { check } from 'k6';
import exec from 'k6/execution';
import http from 'k6/http';
import { sleep } from 'k6';
import { BASE, STRATEGY, SUMMARY } from './lib.js';

const SETTLE_SECONDS = parseInt(__ENV.SETTLE_SECONDS || '6', 10);   // > ewsb.jobs.settle (5 s): `cursor` waits that long

const JOBS = parseInt(__ENV.JOBS || '5000', 10);

const thresholds = { checks: ['rate==1'] };
for (let k = 0; k < Math.ceil(JOBS / 1000); k++) thresholds[`http_req_duration{name:take,taken:${k}k}`] = ['max>=0'];

export const options = {
  scenarios: { consumer: { executor: 'shared-iterations', vus: 1, iterations: JOBS, maxDuration: '30m' } },
  summaryTrendStats: SUMMARY,
  setupTimeout: '10m',
  thresholds,
};

export function setup() {
  const queue = `k6-${STRATEGY}-${Date.now()}`;
  for (let i = 0; i < JOBS; i += 100) {
    const batch = [];
    for (let j = i; j < Math.min(i + 100, JOBS); j++) {
      batch.push(['POST', `${BASE}/queues/${queue}/jobs?strategy=${STRATEGY}`, `job ${j}`, { headers: { 'Content-Type': 'text/plain' } }]);
    }
    http.batch(batch);
  }
  sleep(SETTLE_SECONDS);   // `cursor` only takes jobs older than its settle time
  return { queue };
}

export default function (data) {
  const taken = exec.scenario.iterationInTest;
  const res = http.post(`${BASE}/queues/${data.queue}/take?strategy=${STRATEGY}`, null,
    { tags: { name: 'take', taken: `${Math.floor(taken / 1000)}k` } });
  check(res, { taken: (r) => r.status === 200 });
}
