// VUS readers asking for one URL through the gateway, as fast as they get answers: friends polling a live run, or
// people looking at a leaderboard (measure.py says which).
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const failed = new Counter('requests_failed');

export const options = {
  scenarios: { readers: { executor: 'constant-vus', vus: Number(__ENV.VUS || 1), duration: __ENV.DURATION || '15s',
    gracefulStop: '0s' } },
  summaryTrendStats: ['p(50)', 'p(99)'],
};

export default function () {
  const r = http.get(__ENV.URL, { headers: { 'X-Athlete-Id': __ENV.READER }, timeout: '30s' });
  if (r.status !== 200) {
    failed.add(1);
    console.error(`GET answered ${r.status} ${r.error}`);
  }
}
