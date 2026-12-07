// Episodes 6 and 8: offer far more exports than the workers can run, then stop.
//
//   load-tests/long-running-tasks/measure.sh burst idempotent bounded buffered
//
// 300 exports a second for 30 s: 9,000, about twice what 16 KB of Redis can queue.
// Each export is 1 page (100 ms); 3 workers drain about 30 per second, a tenth of what arrives.
// Every request is a different action, so each carries its own Idempotency-Key.
import exec from 'k6/execution';
import { Counter } from 'k6/metrics';
import { ACCOUNT, submitExport } from './lib.js';

const RATE = parseInt(__ENV.RATE || '300', 10);
const DURATION = __ENV.DURATION || '30s';

const accepted = new Counter('exports_accepted');
const refused = new Counter('exports_refused');
const failed = new Counter('exports_failed');

export const options = {
  scenarios: {
    burst: {
      executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
      preAllocatedVUs: 50, maxVUs: 1000,
    },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:export}': ['max>=0'] },
};

export default function () {
  const res = submitExport(1, { key: `burst-${ACCOUNT}-${exec.scenario.iterationInTest}` });
  if (res.status === 202) accepted.add(1);
  else if (res.status === 503) refused.add(1);
  else failed.add(1);
}
