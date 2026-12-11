// k6 load test: many buyers, few seats.
//
//   ./gradlew :engineering-patterns:contention:bootRun     (in another terminal)
//   k6 run load-tests/contention/book-tickets.js
//   k6 run -e STRATEGY=optimistic -e CAPACITY=500 -e BUYERS=5000 load-tests/contention/book-tickets.js
//   load-tests/contention/measure.sh      (the concurrency sweep for the README)
//
// setup() creates a fresh event, the VUs hammer it, teardown() prints the
// numbers that go on screen: capacity, sold, oversoldBy.

import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const STRATEGY = __ENV.STRATEGY || 'naive';
const CAPACITY = parseInt(__ENV.CAPACITY || '100', 10);
const BUYERS = parseInt(__ENV.BUYERS || '2000', 10);
const VUS = parseInt(__ENV.VUS || '200', 10);

const booked = new Counter('bookings_created');
const soldOut = new Counter('bookings_sold_out');
const errors = new Counter('bookings_errored');

export const options = {
  scenarios: {
    rush: {
      executor: 'shared-iterations',
      vus: VUS,
      iterations: BUYERS,
      maxDuration: '2m',
    },
  },
  thresholds: {
    bookings_errored: ['count==0'],
    // Listed so the summary export carries the booking requests' own timings (not setup/teardown).
    'http_req_duration{name:book}': ['max>=0'],
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

export function setup() {
  const res = http.post(
    `${BASE_URL}/api/events`,
    JSON.stringify({ name: `k6-${STRATEGY}-${Date.now()}`, capacity: CAPACITY }),
    JSON_HEADERS,
  );
  check(res, { 'event created': (r) => r.status === 201 });
  return { eventId: res.json('eventId') };
}

export default function (data) {
  const res = http.post(
    `${BASE_URL}/api/events/${data.eventId}/bookings?strategy=${STRATEGY}`,
    JSON.stringify({ userId: `vu${__VU}-it${__ITER}` }),
    { ...JSON_HEADERS, tags: { name: 'book' } },
  );
  if (res.status === 201) booked.add(1);
  else if (res.status === 409) soldOut.add(1);
  else errors.add(1);
}

export function teardown(data) {
  const stats = http.get(`${BASE_URL}/api/events/${data.eventId}/stats`).json();
  console.log(`\n=== strategy=${STRATEGY} ===`);
  console.log(`capacity        ${stats.capacity}`);
  console.log(`bookings (rows) ${stats.bookings}`);
  console.log(`availableSeats  ${stats.availableSeats}`);
  console.log(`OVERSOLD BY     ${stats.oversoldBy}\n`);
}
