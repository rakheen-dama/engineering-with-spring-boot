// Episodes 5 and 9, the read path: dashboards loading charts.
//
//   CHART=hourly: episode 5's three days, one point per host-hour (raw-scan, avg-of-avgs, rollup)
//   CHART=month:  episode 9's month, one point per host-hour (single-tier, tiered)
//
//   k6 run -e CHART=hourly -e STRATEGY=raw-scan load-tests/timescaledb/charts.js
//   k6 run -e CHART=month  -e STRATEGY=tiered   load-tests/timescaledb/charts.js
//
// setup() loads the data once: the month replays 30 days of samples and jobs, so it takes a minute or so.
import http from 'k6/http';
import { check } from 'k6';
import { BASE, get, DURATION, STRATEGY, SUMMARY, todayUtc } from './lib.js';

const CHART = __ENV.CHART || 'hourly';

export const options = {
  setupTimeout: '5m',
  scenarios: {
    viewers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '50', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { [`http_req_duration{name:${CHART}}`]: ['max>=0'] },
};

export function setup() {
  if (CHART === 'hourly') {
    http.put(`${BASE}/dashboard/reset`, null, { timeout: '5m' });
    return { path: `/dashboard/hourly?strategy=${STRATEGY}&from=2026-01-08T00:00:00Z&to=2026-01-11T00:00:00Z` };
  }
  http.put(`${BASE}/monitoring/reset?strategy=${STRATEGY}&days=30`, null, { timeout: '5m' });
  const to = todayUtc();
  const from = new Date(to.getTime() - 30 * 24 * 3600 * 1000);
  return { path: `/monitoring/chart?strategy=${STRATEGY}&from=${from.toISOString()}&to=${to.toISOString()}` };
}

export default function (data) {
  const res = get(data.path, CHART);
  check(res, { 'charted': (r) => r.status === 200 && r.json().length > 0 });
}
