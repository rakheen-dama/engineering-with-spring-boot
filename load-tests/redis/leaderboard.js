// Episode 7: read the top 10 of a leaderboard of PLAYERS players, over and over. The teardown prints
// how many bytes Redis sent while the readers ran (INFO stats total_net_output_bytes); measure.sh divides
// by the number of reads.
//
//   k6 run -e STRATEGY=scan-sort load-tests/redis/leaderboard.js
//   k6 run -e STRATEGY=zset      load-tests/redis/leaderboard.js
import { check } from 'k6';
import { request, getJson, DURATION, STRATEGY, SUMMARY } from './lib.js';

const PLAYERS = parseInt(__ENV.PLAYERS || '10000', 10);

export const options = {
  setupTimeout: '5m',
  scenarios: {
    readers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '500', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 100, maxVUs: 1000 },
  },
  summaryTrendStats: SUMMARY,
  // The first two only keep the tagged series in the summary; checks rate==1 fails the run if any read failed.
  thresholds: { 'http_req_duration{name:top}': ['max>=0'], 'http_reqs{name:top}': ['count>=0'], checks: ['rate==1'] },
};

export function setup() {
  // The boards are shared keys: seed only once (a rerun adds points to the same players, still PLAYERS of them).
  for (let i = 0; i < PLAYERS; i++) request('POST', `/leaderboard/p${i}?strategy=${STRATEGY}&points=${i + 1}`, undefined, 'seed');
  return { bytes: Number(getJson('/info/stats').total_net_output_bytes) };
}

export default function () {
  const res = request('GET', `/leaderboard?strategy=${STRATEGY}&k=10`, undefined, 'top');
  check(res, { 'ten rows': (r) => r.status === 200 && r.json().length === 10 });
}

export function teardown(before) {
  const after = getJson('/info/stats');
  console.log(`${STRATEGY}: total_net_output_bytes_delta=${Number(after.total_net_output_bytes) - before.bytes}`);
}
