// Readers asking for a window's top 10 through the gateway, as fast as VUS virtual users can. Used by measure.py;
// on its own:
//   k6 run -e VUS=8 -e DURATION=20s -e WINDOW=hour load-tests/top-k/reads.js
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE || 'http://localhost:8900';
const WINDOW = __ENV.WINDOW || 'hour';

export const options = {
  vus: parseInt(__ENV.VUS || '8'),
  duration: __ENV.DURATION || '20s',
  summaryTrendStats: ['avg', 'p(50)', 'p(99)', 'max'],
};

export default function () {
  const res = http.get(`${BASE}/v1/views/top-k?window=${WINDOW}&k=10`);
  check(res, { 'status 200': (r) => r.status === 200 });
}

export function handleSummary(data) {
  return __ENV.SUMMARY ? { [__ENV.SUMMARY]: JSON.stringify(data) } : {};
}
