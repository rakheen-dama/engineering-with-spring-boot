// Episode 9: the latest page of a channel AGE days old (250 messages a day), imported in setup(). VUS users read
// it in a closed loop. measure.sh sweeps AGE for both strategies and asks nodetool for the largest partition.
//
//   k6 run -e STRATEGY=channel-bucket -e AGE=40 load-tests/cassandra/channels.js
import { check } from 'k6';
import { STRATEGY, SUMMARY, closedLoop, doneInWindow, get, inWindow, post } from './lib.js';

const AGE = parseInt(__ENV.AGE || '10', 10);

export const options = {
  scenarios: closedLoop(),
  summaryTrendStats: SUMMARY,
  setupTimeout: '5m',
  thresholds: { 'http_req_duration{name:latest}': ['max>=0'], checks: ['rate==1'] },
};

export function setup() {
  const res = post(`/channels/synthetic?strategy=${STRATEGY}&days=${AGE}`, 'import', '5m');
  if (res.status !== 200) throw new Error(`import failed: ${res.status} ${res.body}`);
  return { channel: res.body };
}

export default function (data) {
  const res = get(`/channels/${data.channel}/history?strategy=${STRATEGY}&limit=50`, 'latest');
  check(res, { 'a full page': (r) => r.status === 200 && r.json().length === 50 });
  if (inWindow()) doneInWindow.add(1);
}
