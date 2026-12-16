// Episode 9: VIEWERS people watching at once, each reporting its position every INTERVAL seconds, REPORTS times
// (through the gateway, with its own X-Viewer-Id).
//   k6 run -e VIEWERS=500 -e REPORTS=30 -e INTERVAL=1 progress.js
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Counter } from 'k6/metrics';

const reports = new Counter('reports_sent');

const GATEWAY = __ENV.GATEWAY || 'http://localhost:8800';
const REPORTS = Number(__ENV.REPORTS || 30);
const INTERVAL = Number(__ENV.INTERVAL || 1);

export const options = {
  scenarios: {
    viewers: { executor: 'per-vu-iterations', vus: Number(__ENV.VIEWERS || 100), iterations: 1, maxDuration: '10m' },
  },
};

export function setup() {
  if (!__ENV.VIDEO) fail('VIDEO (a video id) is required');
}

export default function () {
  const viewer = `k6-${__ENV.RUN || 'run'}-${__VU}`;
  const headers = { 'Content-Type': 'application/json', 'X-Viewer-Id': viewer };
  const video = __ENV.VIDEO;
  // Viewers press play over the first INTERVAL seconds, not all in one instant (a thousand at once overflowed
  // video-service's connection backlog behind the gateway: README "Results").
  sleep(Math.random() * INTERVAL);
  const started = http.post(`${GATEWAY}/me/progress/${video}/sessions`, null, { headers });
  if (!check(started, { 'viewing started': (r) => r.status === 201 })) return;   // no session: no reports
  const session = started.json('session');
  for (let seq = 1; seq <= REPORTS; seq++) {
    const res = http.put(`${GATEWAY}/me/progress/${video}`,
      JSON.stringify({ session, seq, positionSeconds: seq * INTERVAL }), { headers });
    check(res, { applied: (r) => r.status === 200 });
    reports.add(1);
    sleep(INTERVAL);
  }
}
