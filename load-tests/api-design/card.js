// Episode 2: the phone's event card (name, date, venue name, lowest price) for event 1, three ways. Compare
// latency and data_received per iteration.
//   k6 run -e STRATEGY=rest-expand load-tests/api-design/card.js
import http from 'k6/http';
import { check } from 'k6';
import { BASE, STRATEGY, scenario } from './lib.js';

export const options = {
  scenarios: scenario(),
  thresholds: { 'http_req_duration{name:card}': ['max>=0'], checks: ['rate>0.99'] },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

const GRAPHQL = JSON.stringify({ query: '{ event(id: 1) { name startsAt lowestPrice venue { name } } }' });

export default function () {
  let ok;
  if (STRATEGY === 'rest-fixed') {
    const event = http.get(`${BASE}/events/1`, { tags: { name: 'card' } });
    const venue = http.get(`${BASE}/venues/${event.json('venueId')}`, { tags: { name: 'card' } });
    ok = event.status === 200 && venue.status === 200;
  } else if (STRATEGY === 'rest-expand') {
    ok = http.get(`${BASE}/events/1?fields=name,startsAt,lowestPrice&expand=venue`, { tags: { name: 'card' } }).status === 200;
  } else {
    ok = http.post(`${BASE}/graphql`, GRAPHQL, { headers: { 'Content-Type': 'application/json' }, tags: { name: 'card' } }).status === 200;
  }
  check(null, { 'card loaded': () => ok });
}
