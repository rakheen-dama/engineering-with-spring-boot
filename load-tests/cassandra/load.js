// Episode 8b: load a 10,000-ticket venue (40 sections x 250 seats) into a fresh event, `unlogged-batch` (50 rows
// per batch in file order, across sections) or `token-aware` (50 rows of one section per batch). VUS loaders in a
// closed loop.
//
//   k6 run -e STRATEGY=token-aware -e VUS=2 load-tests/cassandra/load.js
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { STRATEGY, SUMMARY, closedLoop, freshId, inWindow, postJson } from './lib.js';

const rows = new Counter('rows_loaded');           // rows of loads that finished inside DURATION
const warned = new Counter('requests_warned');

const tickets = [];
for (let seat = 1; seat <= 250; seat++) {
  for (let section = 1; section <= 40; section++) tickets.push({ sectionId: section, seatId: seat, price: 40 + section * 3 + (seat * 7) % 23 });
}

export const options = {
  scenarios: closedLoop(),
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:load}': ['max>=0'], checks: ['rate==1'] },
};

export default function () {
  const res = postJson(`/events/${freshId()}/load?strategy=${STRATEGY}`, tickets, 'load', '120s');
  if (check(res, { loaded: (r) => r.status === 200 }) && inWindow()) {
    const loaded = res.json();
    rows.add(loaded.rows);
    warned.add(loaded.warned);
  }
}
