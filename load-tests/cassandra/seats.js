// Episode 6: hold a fresh seat (no contention), `lwt` (INSERT ... IF NOT EXISTS, a Paxos round) or
// `read-then-write` (a QUORUM read, then a QUORUM write). measure.sh sweeps VUS.
//
//   k6 run -e STRATEGY=lwt -e VUS=8 load-tests/cassandra/seats.js
import { check } from 'k6';
import { STRATEGY, SUMMARY, closedLoop, doneInWindow, freshId, inWindow, postJson } from './lib.js';

export const options = {
  scenarios: closedLoop(),
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:hold}': ['max>=0'], checks: ['rate==1'] },
};

export default function () {
  const res = postJson(`/events/${freshId()}/seats/A-1/hold?strategy=${STRATEGY}`, { buyer: 1 }, 'hold');
  check(res, { held: (r) => r.status === 201 });
  if (inWindow()) doneInWindow.add(1);
}
