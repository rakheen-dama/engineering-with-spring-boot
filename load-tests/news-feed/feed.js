// VUS readers asking for the first page of their feeds through the gateway, as fast as they get answers. READERS
// accounts, "<PREFIX>0" to "<PREFIX>n", take turns.
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const failed = new Counter('requests_failed');
const readers = Number(__ENV.READERS || 1);

export const options = {
  scenarios: { readers: { executor: 'constant-vus', vus: Number(__ENV.VUS || 1), duration: __ENV.DURATION || '15s',
    gracefulStop: '5s' } },
  summaryTrendStats: ['p(50)', 'p(99)'],
};

export default function () {
  const reader = `${__ENV.PREFIX}${Math.floor(Math.random() * readers)}`;
  const r = http.get(`${__ENV.GATEWAY}/feed?pageSize=${__ENV.PAGE}`, { headers: { 'X-User-Id': reader }, timeout: '30s' });
  if (r.status !== 200 || r.json('items').length !== Number(__ENV.PAGE)) {
    failed.add(1);
    console.error(`GET /feed as ${reader} answered ${r.status} ${r.error}`);
  }
}
