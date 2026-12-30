// Drivers' phones at a steady rate: what a ping costs each store. measure.sh reads Postgres' WAL position and the
// containers' CPU around it.
//
//   k6 run -e RATE=1000 load-tests/uber/pings.js
import http from 'k6/http';
import { check } from 'k6';

const GATEWAY = __ENV.GATEWAY || 'http://localhost:8200';
const RATE = Number(__ENV.RATE || 500);

export const options = {
  scenarios: { pings: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: '15s',
    preAllocatedVUs: 200, maxVUs: 600 } },
  summaryTrendStats: ['med', 'p(95)', 'p(99)'],
};

export default function () {
  const driver = Math.floor(Math.random() * 5000);
  const r = http.post(`${GATEWAY}/v1/drivers/location`, JSON.stringify({
    session: 'k6', seq: Date.now(), lat: -26.2 + Math.random() / 5, lng: 28.0 + Math.random() / 5 }),
    { headers: { 'X-User-Id': `k6-${driver}`, 'Content-Type': 'application/json' } });
  check(r, { 'noted': (x) => x.status === 204 });
}
