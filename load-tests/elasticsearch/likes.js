// Episode 6: a like storm on 10 books. Compare what Elasticsearch did for it:
// indexing.index_total (re-indexes) and docs.deleted (soft-deleted old copies), from GET /likes/stats.
//
//   k6 run -e STRATEGY=per-event-update load-tests/elasticsearch/likes.js
//   k6 run -e STRATEGY=buffered-bulk    load-tests/elasticsearch/likes.js
import { check } from 'k6';
import { post, getJson } from './lib.js';

const STRATEGY = __ENV.STRATEGY || 'buffered-bulk';
const RATE = parseInt(__ENV.RATE || '1000', 10);
const DURATION = __ENV.DURATION || '30s';
const BOOKS = parseInt(__ENV.BOOKS || '10', 10);

export const options = {
  scenarios: {
    storm: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
             preAllocatedVUs: 300, maxVUs: 3000 },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:like}': ['max>=0'] },
};

export function setup() {
  post(`/likes/index?strategy=${STRATEGY}&books=${BOOKS}`, undefined, 'setup');
  return getJson('/likes/stats');
}

export default function () {
  const res = post(`/likes/book-${Math.floor(Math.random() * BOOKS)}?strategy=${STRATEGY}`, undefined, 'like');
  check(res, { 'accepted': (r) => r.status === 200 });
}

export function teardown(before) {
  post(`/likes/flush?strategy=${STRATEGY}`, undefined, 'flush');
  const after = getJson('/likes/stats');
  console.log(`${STRATEGY}: index_ops=${after.indexOperations - before.indexOperations} ` +
              `docs_deleted=${after.deletedDocs} segments=${after.segments}`);
}
