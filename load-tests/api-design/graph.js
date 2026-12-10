// Episode 3: a GraphQL list of 100 events with their venues. graphql-naive runs 101 SQL statements per request,
// graphql-batched 2.
//   k6 run -e STRATEGY=graphql-batched load-tests/api-design/graph.js
import http from 'k6/http';
import { check } from 'k6';
import { BASE, STRATEGY, scenario } from './lib.js';

export const options = {
  scenarios: scenario(),
  thresholds: { 'http_req_duration{name:events}': ['max>=0'], checks: ['rate>0.99'] },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

const QUERY = JSON.stringify({ query: '{ events(first: 100) { name venue { name city } } }' });

export default function () {
  const reply = http.post(`${BASE}/graphql?strategy=${STRATEGY}`, QUERY,
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'events' } });
  check(reply, { '100 events with venues': (r) => r.status === 200 && r.json('data.events').length === 100 });
}
