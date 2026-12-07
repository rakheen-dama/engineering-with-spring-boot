// Episodes 1-2: exports and cheap profile reads on the same web tier.
//
//   k6 run -e STRATEGY=sync   load-tests/long-running-tasks/exports.js
//   k6 run -e STRATEGY=queued load-tests/long-running-tasks/exports.js
//
// Each export is 40 pages (4 s of CPU at the default 100 ms/page). The client gives up after
// 2 s, like a load balancer, and the user tries once more. Profile reads measure what the
// export traffic does to everyone else.
import http from 'k6/http';
import { Counter } from 'k6/metrics';
import { ACCOUNT, BASE_URL, submitExport } from './lib.js';

const EXPORT_RATE = parseInt(__ENV.EXPORT_RATE || '2', 10);
const PROFILE_RATE = parseInt(__ENV.PROFILE_RATE || '50', 10);
const DURATION = __ENV.DURATION || '60s';

const answered = new Counter('exports_answered');
const timedOut = new Counter('exports_timed_out');
const failed = new Counter('exports_failed');      // any other answer: a refusal (503) or an error

// k6's error code for "the request timed out" (https://grafana.com/docs/k6/latest/javascript-api/error-codes/).
const REQUEST_TIMEOUT = 1050;

export const options = {
  scenarios: {
    exports: {
      executor: 'constant-arrival-rate', exec: 'exportOnce', rate: EXPORT_RATE, timeUnit: '1s',
      duration: DURATION, preAllocatedVUs: 50, maxVUs: 500,
    },
    profiles: {
      executor: 'constant-arrival-rate', exec: 'profile', rate: PROFILE_RATE, timeUnit: '1s',
      duration: DURATION, preAllocatedVUs: 20, maxVUs: 200,
    },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    'http_req_duration{name:profile}': ['max>=0'],
    'http_req_duration{name:export}': ['max>=0'],
  },
};

export function exportOnce() {
  for (let attempt = 0; attempt < 2; attempt++) {     // a timeout gets one more click
    const res = submitExport(40, { timeout: '2s' });
    if (res.status === 200 || res.status === 202) {
      answered.add(1);
      return;
    }
    if (res.error_code !== REQUEST_TIMEOUT) {
      failed.add(1);                                  // an answer, just not a good one: no retry
      return;
    }
    timedOut.add(1);
  }
}

export function profile() {
  http.get(`${BASE_URL}/accounts/${ACCOUNT}/profile`, { tags: { name: 'profile' } });
}
