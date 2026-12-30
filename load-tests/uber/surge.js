// The concert is over: RIDES people at one place ask for a ride in the same moment. Measures how long each looks at
// "finding a driver", and how many end without one.
//
//   k6 run -e RIDES=500 -e SILENT=20 load-tests/uber/surge.js        (the system must be up: --profile app)
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const GATEWAY = __ENV.GATEWAY || 'http://localhost:8200';
const CITY = __ENV.CITY || 'http://localhost:8204';
const RIDES = Number(__ENV.RIDES || 200);
const SILENT = Number(__ENV.SILENT || 20);            // percent of the drivers who never answer
const RUN = `${Date.now() % 1000000}`;
const VENUE = { lat: -26.2348, lng: 27.9826 };

const matchTime = new Trend('match_seconds');
const matched = new Counter('rides_matched');
const none = new Counter('rides_without_driver');
const open = new Counter('rides_never_settled');

export const options = {
  scenarios: { surge: { executor: 'per-vu-iterations', vus: RIDES, iterations: 1, maxDuration: '100s' } },
  summaryTrendStats: ['med', 'p(95)', 'max'],
};

export function setup() {
  // The drivers of an earlier run go home. location-service believes in them for another 30 s (episode 3b), and every
  // offer to one of them would cost a rider ten seconds.
  if (http.get(`${CITY}/drivers`).json().length > 0) {
    http.del(`${CITY}/drivers`);
    sleep(32);
  }
  http.post(`${CITY}/drivers?prefix=d${RUN}&count=${Math.round(RIDES * 1.5)}&lat=${VENUE.lat}&lng=${VENUE.lng}`
    + `&radiusMetres=1500&silentPercent=${SILENT}&thinkMillis=2000&rideSeconds=600`);
  sleep(5);                                           // everybody has pinged
}

export default function () {
  const headers = { 'X-User-Id': `rider-${RUN}-${__VU}`, 'Content-Type': 'application/json' };
  const fare = http.post(`${GATEWAY}/v1/fares`, JSON.stringify({
    pickup: VENUE, destination: { lat: -26.1076, lng: 28.0567 } }), { headers });
  if (!check(fare, { 'estimate': (r) => r.status === 201 })) { open.add(1); return; }
  const ride = http.post(`${GATEWAY}/v1/rides`, JSON.stringify({ fareId: fare.json('fareId') }), { headers });
  if (!check(ride, { 'request taken': (r) => r.status === 201 })) { open.add(1); return; }
  const start = Date.now();
  const url = `${GATEWAY}/v1/rides/${ride.json('rideId')}`;
  while (Date.now() - start < 75000) {
    sleep(1 + Math.random());
    const now = http.get(url, { headers });
    if (now.status !== 200) continue;
    const status = now.json('status');
    if (status === 'MATCHED') { matched.add(1); matchTime.add((Date.now() - start) / 1000); return; }
    if (status === 'NO_DRIVERS') { none.add(1); return; }
  }
  open.add(1);
}
