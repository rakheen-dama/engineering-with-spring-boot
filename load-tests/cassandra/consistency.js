// Episode 4: rename then read straight back, at ONE/ONE (`one`) or QUORUM/QUORUM (`quorum`), with VUS users in a
// closed loop, all nodes up. A read that doesn't return the name just written (404 or the old value) counts in
// `stale_reads`. measure.sh sweeps VUS; the ratio between the strategies is the price of overlapping reads and writes.
//
//   k6 run -e STRATEGY=quorum -e VUS=32 load-tests/cassandra/consistency.js
import { check } from 'k6';
import { Rate } from 'k6/metrics';
import { STRATEGY, SUMMARY, closedLoop, doneInWindow, freshId, get, inWindow, putText } from './lib.js';

const staleReads = new Rate('stale_reads');

export const options = {
  scenarios: closedLoop(),
  summaryTrendStats: SUMMARY,
  thresholds: {
    'http_req_duration{name:rename}': ['max>=0'], 'http_req_duration{name:read}': ['max>=0'],
    stale_reads: ['rate>=0'], checks: ['rate==1'],
  },
};

export default function () {
  const user = freshId();
  const path = `/users/${user}/display-name?strategy=${STRATEGY}`;
  check(putText(path, `user ${user}`, 'rename'), { renamed: (r) => r.status === 200 });
  const read = get(path, 'read');
  check(read, { answered: (r) => r.status === 200 || r.status === 404 });
  staleReads.add(!(read.status === 200 && read.body === `user ${user}`));
  if (inWindow()) doneInWindow.add(1);
}
