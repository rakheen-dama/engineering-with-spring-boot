// k6 load test for the capstone (episode 9): a flash sale on interchangeable stock.
//
//   ./gradlew :engineering-patterns:contention:bootRun     (in another terminal)
//   k6 run load-tests/contention/reserve-inventory.js
//   k6 run -e STOCK=5000 -e BUYERS=20000 -e VUS=400 -e CLAIM_RATE=0.7 load-tests/contention/reserve-inventory.js
//
// Each buyer reserves 1 unit. CLAIM_RATE of the successful ones "pay" (claim);
// the rest abandon checkout, and their holds simply expire.

import http from 'k6/http';
import { check } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const STRATEGY = __ENV.STRATEGY || 'unit-pool';
const STOCK = parseInt(__ENV.STOCK || '1000', 10);
const BUYERS = parseInt(__ENV.BUYERS || '5000', 10);
const VUS = parseInt(__ENV.VUS || '200', 10);
const CLAIM_RATE = parseFloat(__ENV.CLAIM_RATE || '1.0');
const TTL_SECONDS = parseInt(__ENV.TTL_SECONDS || '600', 10);

const reserved = new Counter('reservations_granted');
const outOfStock = new Counter('reservations_out_of_stock');
const claimed = new Counter('claims_succeeded');
const errors = new Counter('requests_errored');
const reserveLatency = new Trend('reserve_latency', true);

export const options = {
  scenarios: {
    flash_sale: {
      executor: 'shared-iterations',
      vus: VUS,
      iterations: BUYERS,
      maxDuration: '5m',
    },
  },
  thresholds: {
    requests_errored: ['count==0'],
  },
};

const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

export function setup() {
  const res = http.post(
    `${BASE_URL}/api/items`,
    JSON.stringify({ name: `k6-${STRATEGY}-${Date.now()}`, onHand: STOCK }),
    JSON_HEADERS,
  );
  check(res, { 'item created': (r) => r.status === 201 });
  return { itemId: res.json('itemId') };
}

export default function (data) {
  const res = http.post(
    `${BASE_URL}/api/items/${data.itemId}/reservations?strategy=${STRATEGY}&quantity=1&ttlSeconds=${TTL_SECONDS}`,
    JSON.stringify({ userId: `vu${__VU}-it${__ITER}` }),
    JSON_HEADERS,
  );
  reserveLatency.add(res.timings.duration);

  if (res.status === 409) {
    outOfStock.add(1);
    return;
  }
  if (res.status !== 201) {
    errors.add(1);
    return;
  }
  reserved.add(1);

  if (Math.random() < CLAIM_RATE) {
    const claim = http.post(`${BASE_URL}/api/holds/${res.json('holdId')}/claim?strategy=${STRATEGY}`, null);
    if (claim.status === 200) claimed.add(1);
    else errors.add(1);
  }
}

export function teardown(data) {
  const stats = http.get(`${BASE_URL}/api/items/${data.itemId}/stats`).json();
  console.log(`\n=== strategy=${STRATEGY} stock=${STOCK} ===`);
  console.log(`on hand (ledger)   ${stats.onHand}`);
  console.log(`claimed units      ${stats.claimedUnits}`);
  console.log(`actively held      ${stats.activelyHeld}`);
  console.log(`pool rows          ${stats.poolRows}`);
  console.log(`ledger consistent  ${stats.onHand + stats.claimedUnits === STOCK}\n`);
}
