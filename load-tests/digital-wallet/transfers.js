// Transfers through the gateway, as fast as VUS clients can send them (closed model: each client waits for its
// answer). measure.py writes the accounts file: with a target, client n pays it from its own payer (no contention on
// the payers); without, each transfer goes between two random accounts of the set, either way round.
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const GATEWAY = __ENV.GATEWAY || 'http://127.0.0.1:8700';
const accounts = JSON.parse(open(__ENV.ACCOUNTS));

const completed = new Counter('transfers_completed');
const serialization = new Counter('refused_40001');   // could not serialize access (episode 4b)
const deadlock = new Counter('refused_40P01');        // deadlock victim (episode 4)
const lockTimeout = new Counter('refused_55P03');     // waited past lock_timeout
const noConnection = new Counter('refused_no_connection');  // the pool had no connection within 2 s
const other = new Counter('refused_other');

export const options = {
  vus: Number(__ENV.VUS || 1),
  duration: __ENV.DURATION || '15s',
  summaryTrendStats: ['avg', 'p(50)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:transfer}': ['p(99)<600000'] },   // never fails; exports the submetric
};

export default function () {
  let from, to;
  if (accounts.target) {
    from = accounts.payers[(__VU - 1) % accounts.payers.length];
    to = accounts.target;
  } else {
    const i = Math.floor(Math.random() * accounts.payers.length);
    let j = Math.floor(Math.random() * (accounts.payers.length - 1));
    if (j >= i) j++;
    from = accounts.payers[i];
    to = accounts.payers[j];
  }
  const res = http.post(`${GATEWAY}/transfers`, JSON.stringify({ from, to, amount: 1 }), {
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `${__VU}-${__ITER}-${Date.now()}` },
    tags: { name: 'transfer' },
    timeout: '30s',
  });
  if (res.status === 201) {
    completed.add(1);
    return;
  }
  let state = null, type = null;
  try { state = res.json('error.sqlState'); type = res.json('error.type'); } catch (e) { /* not JSON */ }
  if (type === 'database_busy') noConnection.add(1);
  else if (state === '40001') serialization.add(1);
  else if (state === '40P01') deadlock.add(1);
  else if (state === '55P03') lockTimeout.add(1);
  else other.add(1);
}
