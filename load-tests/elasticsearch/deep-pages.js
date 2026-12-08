// Episode 7: walk the whole catalogue (9,500 books, just under max_result_window so from-size still runs)
// in pages of 500, over and over. from-size re-collects every earlier page on every shard; pit doesn't.
//
//   k6 run -e STRATEGY=from-size load-tests/elasticsearch/deep-pages.js
//   k6 run -e STRATEGY=pit       load-tests/elasticsearch/deep-pages.js
import http from 'k6/http';
import { check } from 'k6';
import { BASE, post } from './lib.js';

const STRATEGY = __ENV.STRATEGY || 'pit';
const BOOKS = parseInt(__ENV.BOOKS || '9500', 10);

export const options = {
  scenarios: {
    walkers: { executor: 'constant-vus', vus: parseInt(__ENV.VUS || '4', 10), duration: __ENV.DURATION || '30s' },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:walk}': ['max>=0'] },
};

export function setup() {
  post(`/catalog/seed?books=${BOOKS}`, undefined, 'setup');
}

export default function () {
  const res = http.get(`${BASE}/catalog/walk?strategy=${STRATEGY}&pageSize=500`, { tags: { name: 'walk' } });
  check(res, { 'saw every book once': (r) => r.status === 200 && r.json().distinct === BOOKS });
}
