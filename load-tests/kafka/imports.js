// Episode 6: bulk imports of 2,000 scans, one after another. Each response carries the producer's own
// request count; teardown-free: the summary's http_req_duration is the time per import.
//
//   k6 run -e STRATEGY=send-each load-tests/kafka/imports.js
//   k6 run -e STRATEGY=batched   load-tests/kafka/imports.js
import { check } from 'k6';
import { post } from './lib.js';

const STRATEGY = __ENV.STRATEGY || 'batched';
const COUNT = parseInt(__ENV.COUNT || '2000', 10);

export const options = {
  scenarios: {
    imports: { executor: 'shared-iterations', vus: 1, iterations: parseInt(__ENV.IMPORTS || '10', 10) },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:import}': ['max>=0'] },
};

export default function () {
  const res = post(`/imports?strategy=${STRATEGY}&count=${COUNT}`, undefined, 'import');
  check(res, { 'imported': (r) => r.status === 200 });
  if (__ITER === 0) console.log(`${STRATEGY}: requests_per_import=${res.json().requests} for ${COUNT} scans`);
}
