// Creates orders through the gateway at a constant rate: every order is one order.created event, which
// delivery-service fans out to the account's endpoints. measure.py sets the account, rate and duration and reads
// what the receiver got; this script only reports the order API's own latency.
import http from 'k6/http';
import { check } from 'k6';

export const options = {
  scenarios: {
    orders: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 10),
      timeUnit: '1s',
      duration: __ENV.DURATION || '20s',
      preAllocatedVUs: 20,
      maxVUs: 100,
    },
  },
};

const GATEWAY = __ENV.GATEWAY || 'http://127.0.0.1:8400';

export default function () {
  const res = http.post(`${GATEWAY}/accounts/${__ENV.ACCOUNT}/orders`, JSON.stringify({ amountCents: 1000 }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'create order' },
  });
  check(res, { 'order created': (r) => r.status === 201 });
}
