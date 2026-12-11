// Episode 2: "every message user k6-reader sent", by Scan + filter or by Query on the GSI, as the table grows.
// setup() adds SEED messages from other users (measure.sh grows the table between runs) and, once, the five
// messages k6-reader sent. Each read records the read units and ScannedCount DynamoDB reported.
//
//   k6 run -e STRATEGY=scan-filter -e SEED=1000 load-tests/dynamodb/reads.js
//   k6 run -e STRATEGY=gsi-query load-tests/dynamodb/reads.js
import http from 'k6/http';
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { BASE, DURATION, STRATEGY, SUMMARY, postJson, get, capacity, scanned } from './lib.js';

const readUnits = new Trend('read_units');
const itemsRead = new Trend('items_read');

export const options = {
  setupTimeout: '5m',
  scenarios: {
    readers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '50', 10), timeUnit: '1s',
               duration: DURATION, gracefulStop: '0s', preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: ['avg', ...SUMMARY],
  thresholds: { 'http_req_duration{name:read}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  const seed = parseInt(__ENV.SEED || '0', 10);
  for (let i = 0; i < seed; i += 100) {
    const batch = [];
    for (let j = i; j < Math.min(seed, i + 100); j++) {
      batch.push(['POST', `${BASE}/chats/k6-chat-${j % 200}/messages`,
        JSON.stringify({ userId: `k6-user-${j % 50}`, text: `message ${j} `.padEnd(100, '.'), attachments: 0 }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: 'seed' } }]);
    }
    const failed = http.batch(batch).filter((r) => r.status !== 200);
    if (failed.length > 0) throw new Error(`${failed.length} seed messages failed, e.g. ${failed[0].status} ${failed[0].body}`);
  }
  if (get('/users/k6-reader/messages?strategy=gsi-query', 'setup').json().length === 0) {
    for (let i = 0; i < 5; i++) {
      const r = postJson('/chats/k6-chat-0/messages', { userId: 'k6-reader', text: `mine ${i}`, attachments: 0 }, 'seed');
      if (r.status !== 200) throw new Error(`k6-reader message ${i} failed: ${r.status} ${r.body}`);
    }
  }
}

export default function () {
  const res = get(`/users/k6-reader/messages?strategy=${STRATEGY}`, 'read');
  check(res, { 'five messages': (r) => r.status === 200 && r.json().length === 5 });
  readUnits.add(capacity(res));
  itemsRead.add(scanned(res));
}
