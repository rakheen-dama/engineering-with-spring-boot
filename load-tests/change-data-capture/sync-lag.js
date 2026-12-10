// Episodes 1-3: how long after a price change does the strategy's search copy show it?
// Each iteration creates a product, reprices it, then polls GET /products/{id}/search-copy (a realtime GET,
// no refresh needed) until it reports version 2. sync_lag_ms is from just before the reprice request to then.
//
//   ./gradlew :key-technologies:change-data-capture:bootRun     # in another terminal
//   k6 run -e STRATEGY=cdc load-tests/change-data-capture/sync-lag.js
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const STRATEGY = __ENV.STRATEGY || 'cdc';
const RATE = Number(__ENV.RATE || 20);              // repricings per second

const lag = new Trend('sync_lag_ms', true);
const neverSynced = new Counter('never_synced');    // still old after 10 s

export const options = {
  summaryTrendStats: ['count', 'med', 'p(95)', 'p(99)', 'max'],
  // A threshold is what makes k6 export the per-request submetric; the limit itself is not the point.
  thresholds: { 'http_req_duration{name:reprice}': ['p(99)<60000'] },
  scenarios: {
    writes: {
      executor: 'constant-arrival-rate',
      rate: RATE, timeUnit: '1s', duration: __ENV.DURATION || '30s',
      preAllocatedVUs: 50, maxVUs: 400,
    },
  },
};

export default function () {
  const created = http.post(`${BASE}/products?strategy=${STRATEGY}&name=k6&price=10.00`, null, { tags: { name: 'create' } });
  const id = created.json('id');
  const started = Date.now();
  http.put(`${BASE}/products/${id}/price?strategy=${STRATEGY}&price=11.00`, null, { tags: { name: 'reprice' } });
  while (Date.now() - started < 10000) {
    const copy = http.get(`${BASE}/products/${id}/search-copy?strategy=${STRATEGY}`, { tags: { name: 'search-copy' } });
    if (copy.status === 200 && copy.json('doc.version') === 2) {
      lag.add(Date.now() - started);
      return;
    }
    sleep(0.02);
  }
  neverSynced.add(1);
}
