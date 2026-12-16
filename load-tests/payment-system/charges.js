// Charges at a constant rate (create an intent, then charge it: two signed requests) while reading one intent's
// status at another constant rate, through the gateway. measure.py sets the rates and reads the results; the
// network's latency is set on the network stand-in beforehand.
import http from 'k6/http';
import crypto from 'k6/crypto';
import { check } from 'k6';

const GATEWAY = __ENV.GATEWAY || 'http://127.0.0.1:8600';
const PK = __ENV.PK || 'pk_test_demo00000000000000000000';
const SK = __ENV.SK || 'sk_test_demo0000000000000000000000000000';

export const options = {
  scenarios: {
    charges: {
      executor: 'constant-arrival-rate', exec: 'charge',
      rate: Number(__ENV.CHARGES || 20), timeUnit: '1s', duration: __ENV.DURATION || '20s',
      preAllocatedVUs: 50, maxVUs: 400,
    },
    reads: {
      executor: 'constant-arrival-rate', exec: 'read',
      rate: Number(__ENV.READS || 20), timeUnit: '1s', duration: __ENV.DURATION || '20s',
      preAllocatedVUs: 20, maxVUs: 200,
    },
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(99)', 'max'],
  // Never fail: they make k6 export each request type's latency (a submetric appears only when a threshold names it).
  thresholds: {
    'http_req_duration{name:status read}': ['p(99)<600000'],
    'http_req_duration{name:charge}': ['p(99)<600000'],
  },
};

// Signed as the gateway expects: HMAC-SHA256 over timestamp, nonce, method, path and the body's SHA-256.
function signed(method, path, body) {
  const timestamp = String(Math.floor(Date.now() / 1000));
  const nonce = `${Date.now()}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;
  const canonical = [timestamp, nonce, method, path, crypto.sha256(body || '', 'hex')].join('\n');
  return {
    'Content-Type': 'application/json', 'X-Api-Key': PK, 'X-Timestamp': timestamp, 'X-Nonce': nonce,
    'X-Signature': 'v1=' + crypto.hmac('sha256', SK, canonical, 'hex'),
  };
}

function post(path, body, name) {
  return http.post(GATEWAY + path, body, { headers: signed('POST', path, body), tags: { name }, timeout: '30s' });
}

export function setup() {
  const created = post('/v1/payment-intents', JSON.stringify({ amount: 100, currency: 'usd' }), 'create intent');
  return { readIntent: created.json('id') };
}

export function charge() {
  const created = post('/v1/payment-intents', JSON.stringify({ amount: 2499, currency: 'usd' }), 'create intent');
  if (!check(created, { 'intent created': (r) => r.status === 201 })) return;
  const path = `/v1/payment-intents/${created.json('id')}/transactions`;
  const body = JSON.stringify({ type: 'charge', card: { number: '4242424242424242', expMonth: 12, expYear: 2030, cvc: '123' } });
  const res = post(path, body, 'charge');
  check(res, { 'charge succeeded': (r) => r.status === 201 && r.json('status') === 'succeeded' });
}

export function read(data) {
  const path = `/v1/payment-intents/${data.readIntent}`;
  const res = http.get(GATEWAY + path, { headers: signed('GET', path, ''), tags: { name: 'status read' }, timeout: '30s' });
  check(res, { 'status read': (r) => r.status === 200 });
}
