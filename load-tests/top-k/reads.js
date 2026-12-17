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

// measure.py reads the whole summary from SUMMARY; run on its own, the main numbers go to the terminal.
export function handleSummary(data) {
  if (__ENV.SUMMARY) {
    return { [__ENV.SUMMARY]: JSON.stringify(data) };
  }
  const m = data.metrics, d = m.http_req_duration.values;
  return {
    stdout: `requests ${m.http_reqs.values.count} (${m.http_reqs.values.rate.toFixed(0)}/s), `
      + `failed ${m.http_req_failed.values.passes}, p50 ${d['p(50)'].toFixed(1)} ms, p99 ${d['p(99)'].toFixed(1)} ms\n`,
  };
}
