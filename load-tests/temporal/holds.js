// Episode 4: a flash sale. HOLDS shoppers each hold one unit for 60 s at once; nobody pays. The worker
// has 4 activity slots. The teardown prints the activity backlog Temporal reports for the strategy's
// queue: hold-in-activity queues every hold beyond the fourth; durable-timer queues none.
//
//   k6 run -e STRATEGY=hold-in-activity load-tests/temporal/holds.js
//   k6 run -e STRATEGY=durable-timer    load-tests/temporal/holds.js
import { check, sleep } from 'k6';
import { request, getJson, STRATEGY, SUMMARY } from './lib.js';

const HOLDS = parseInt(__ENV.HOLDS || '200', 10);

export const options = {
  scenarios: {
    sale: { executor: 'shared-iterations', vus: 50, iterations: HOLDS, maxDuration: '2m' },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:hold}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  return { run: `k6-${STRATEGY}-${Date.now()}` };
}

export default function (data) {
  const res = request('POST', `/holds/${data.run}-${__VU}-${__ITER}?strategy=${STRATEGY}&seconds=60`, undefined, 'hold');
  check(res, { 'held': (r) => r.status === 202 });
}

export function teardown() {
  sleep(5); // let the worker pick up what it can
  console.log(`${STRATEGY}: activity_backlog=${getJson(`/task-queues/${STRATEGY}/backlog?type=activity`).backlog}`);
}
