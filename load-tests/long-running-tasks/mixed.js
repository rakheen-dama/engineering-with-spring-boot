// Episode 7: a steady stream of short exports with long ones mixed in.
//
//   load-tests/long-running-tasks/measure.sh mixed bounded split-queues
//
// Every 2 s a 40-page export (4 s); 10 one-page exports (100 ms) per second. Waits are read
// from Postgres afterwards (completed_at - created_at), by measure.sh.
import { submitExport } from './lib.js';

const DURATION = __ENV.DURATION || '60s';

export const options = {
  scenarios: {
    long: { executor: 'constant-arrival-rate', exec: 'longExport', rate: 1, timeUnit: '2s', duration: DURATION, preAllocatedVUs: 5 },
    short: { executor: 'constant-arrival-rate', exec: 'shortExport', rate: 10, timeUnit: '1s', duration: DURATION, preAllocatedVUs: 20 },
  },
};

export function longExport() {
  submitExport(40);
}

export function shortExport() {
  submitExport(1);
}
