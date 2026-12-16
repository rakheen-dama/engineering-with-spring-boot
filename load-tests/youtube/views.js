// Episode 7: viewers opening one popular video's page (GET /videos/{id} through the gateway), at a fixed rate.
//   k6 run -e VIDEO=<id> -e RATE=500 -e DURATION=10s views.js
import http from 'k6/http';
import { check } from 'k6';

const GATEWAY = __ENV.GATEWAY || 'http://localhost:8800';

export const options = {
  scenarios: {
    views: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 200),
      timeUnit: '1s',
      duration: __ENV.DURATION || '10s',
      preAllocatedVUs: 50,
      maxVUs: 400,
    },
  },
  summaryTrendStats: ['p(50)', 'p(99)'],
};

export default function () {
  const res = http.get(`${GATEWAY}/videos/${__ENV.VIDEO}`);
  check(res, { 'ok and ready': (r) => r.status === 200 && r.json('status') === 'READY' });
}
