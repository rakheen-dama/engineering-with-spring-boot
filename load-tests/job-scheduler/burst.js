// JOBS jobs, created through the gateway by 32 users at once, all due at the same moment (DUE, ISO time), or within
// WINDOW minutes of it.
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const failed = new Counter('requests_failed');

export const options = {
  scenarios: { create: { executor: 'shared-iterations', vus: 32, iterations: Number(__ENV.JOBS), maxDuration: '60s' } },
  summaryTrendStats: ['p(50)', 'p(99)'],
  thresholds: { requests_failed: ['count==0'] },
};

export default function () {
  const job = { task: 'send-email', at: __ENV.DUE, windowMinutes: Number(__ENV.WINDOW || 0),
    parameters: { to: 'ada@example.com' } };
  const r = http.post(`${__ENV.GATEWAY}/v1/jobs`, JSON.stringify(job),
    { headers: { 'Content-Type': 'application/json', 'X-User-Id': `user-${__VU}` }, timeout: '30s' });
  if (r.status !== 201) {
    failed.add(1);
    console.error(`POST /v1/jobs answered ${r.status} ${r.error}`);
  }
}
