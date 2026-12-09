// Episode 6: bidders on one auction, all at once. Every bid is a random amount; at the end the teardown
// counts "forks": accepted bids that beat the same maximum, which a correct strategy never produces.
//
//   k6 run -e STRATEGY=read-check-write load-tests/postgres/bids.js
//   STRATEGY: read-check-write, for-update, serializable-retry, occ-version
import http from 'k6/http';
import { check } from 'k6';
import { BASE, post, DURATION, STRATEGY, SUMMARY } from './lib.js';

export const options = {
  scenarios: {
    bidders: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '300', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 100, maxVUs: 1000 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:bid}': ['max>=0'] },
};

export function setup() {
  http.put(`${BASE}/auctions/1?price=0`);
}

export default function () {
  const amount = 1 + Math.floor(Math.random() * 1e9);
  const res = post(`/auctions/1/bids?userId=${__VU}&amount=${amount}&strategy=${STRATEGY}`, 'bid');
  check(res, { 'ok': (r) => r.status === 200 });
}

export function teardown() {
  const bids = http.get(`${BASE}/auctions/1/bids`).json();
  const outbid = bids.map((b) => b.outbid);
  const forks = outbid.length - new Set(outbid).size;
  console.log(`${STRATEGY}: accepted=${bids.length} forks=${forks}`);
}
