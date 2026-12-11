// Episode 4: read a business's header (name and city) when it has REVIEWS reviews of about 2 KB each.
// embedded-reviews keeps them in the business item; separate-reviews keeps one item per review.
//
//   k6 run -e STRATEGY=embedded-reviews -e REVIEWS=150 load-tests/dynamodb/reviews.js
import http from 'k6/http';
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { BASE, DURATION, STRATEGY, SUMMARY, get, capacity } from './lib.js';

const readUnits = new Trend('read_units');
const REVIEWS = parseInt(__ENV.REVIEWS || '50', 10);
const ID = `k6-biz-${STRATEGY}-${REVIEWS}-${__ENV.RUN || Date.now()}`;

export const options = {
  setupTimeout: '5m',
  scenarios: {
    readers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '200', 10), timeUnit: '1s',
               duration: DURATION, gracefulStop: '0s', preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: ['avg', ...SUMMARY],
  thresholds: { 'http_req_duration{name:header}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  const json = { headers: { 'Content-Type': 'application/json' }, tags: { name: 'setup' } };
  const created = http.put(`${BASE}/businesses/${ID}?strategy=${STRATEGY}`, JSON.stringify({ name: 'Taqueria Sol', city: 'Cape Town' }), json);
  if (created.status !== 200) throw new Error(`creating ${ID} failed: ${created.status} ${created.body}`);
  const text = 'Great tacos, slow service. '.repeat(75);
  for (let i = 0; i < REVIEWS; i++) {   // one at a time: the embedded list is appended in place
    const r = http.post(`${BASE}/businesses/${ID}/reviews?strategy=${STRATEGY}`, JSON.stringify({ author: `r${i}`, stars: 4, text }), json);
    if (r.status !== 200) throw new Error(`review ${i} of ${REVIEWS} failed: ${r.status} ${r.body}`);   // the fixture must be what the label says
  }
  return { id: ID };
}

export default function (data) {
  const res = get(`/businesses/${data.id}?strategy=${STRATEGY}`, 'header');
  check(res, { 'found': (r) => r.status === 200 });
  readUnits.add(capacity(res));
}
