// Episode 4: list a book, then read it straight back - at a steady rate.
// Reports how often the read saw the write, write+read latency, and what Elasticsearch says it cost
// (refresh.external_total and segment count), read from GET /fresh-books/stats in teardown.
//
//   k6 run -e STRATEGY=refresh-every-write load-tests/elasticsearch/fresh-writes.js
//   k6 run -e STRATEGY=wait-for            load-tests/elasticsearch/fresh-writes.js
import http from 'k6/http';
import { check } from 'k6';
import { Rate } from 'k6/metrics';
import exec from 'k6/execution';
import { BASE, JSON_HEADERS, post, getJson } from './lib.js';

const STRATEGY = __ENV.STRATEGY || 'wait-for';
const RATE = parseInt(__ENV.RATE || '200', 10);
const DURATION = __ENV.DURATION || '30s';
const sawOwnWrite = new Rate('saw_own_write');

export const options = {
  scenarios: {
    listings: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
                preAllocatedVUs: 300, maxVUs: 2000 },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:save-and-read}': ['max>=0'] },
};

export function setup() {
  post(`/fresh-books/index?strategy=${STRATEGY}`, undefined, 'setup');
  return getJson('/fresh-books/stats');
}

export default function () {
  const id = `k6-${exec.scenario.iterationInTest}`;
  const res = http.put(`${BASE}/fresh-books/${id}?strategy=${STRATEGY}`,
    JSON.stringify({ title: `Book ${id}`, author: 'k6', description: '', price: 9.99,
                     publishDate: '2024-01-01', categories: ['fiction'] }),
    Object.assign({ tags: { name: 'save-and-read' } }, JSON_HEADERS));
  sawOwnWrite.add(res.status === 200);
  check(res, { 'no error': (r) => r.status === 200 || r.status === 404 });
}

export function teardown(before) {
  const after = getJson('/fresh-books/stats');
  console.log(`${STRATEGY}: refreshes=${after.externalRefreshes - before.externalRefreshes} ` +
              `index_ops=${after.indexOperations - before.indexOperations} segments=${after.segments}`);
}
