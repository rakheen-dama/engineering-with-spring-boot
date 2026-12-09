// Posts batches of clicks to POST /clicks?topic=, which puts them on Kafka for the running Flink job.
// k6 measures the app's ingest; what Flink did with the clicks is read from its REST API by measure.sh.
//
//   RATE      batches per second (default 40)
//   BATCH     clicks per batch (default 50)  -> 2,000 clicks/s by default
//   HOT       share of clicks for one viral ad, 0..1 (default 0: 20 ads, evenly)
//   DUPLICATE share of clicks sent twice with the same id, 0..1 (default 0)
//   SPEED     event time runs this many times faster than the clock (default 60: a 30 s run covers
//             30 minutes, so 5-minute windows close and 10-minute dedup timers fire)
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { DURATION, TOPIC, postJson } from './lib.js';

const RATE = Number(__ENV.RATE || 40);
const BATCH = Number(__ENV.BATCH || 50);
const HOT = Number(__ENV.HOT || 0);
const DUPLICATE = Number(__ENV.DUPLICATE || 0);
const SPEED = Number(__ENV.SPEED || 60);

// Clicks the app accepted (it answers only after Kafka has them); a rejected batch fails the run.
export const clicksSent = new Counter('clicks_sent');

export const options = {
  scenarios: {
    ingest: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
              preAllocatedVUs: 20, maxVUs: 200 },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { checks: ['rate==1'] },
};

export function setup() {
  return { start: Date.now() };
}

export default function (data) {
  const eventTime = data.start + (Date.now() - data.start) * SPEED;
  const clicks = [];
  for (let i = 0; i < BATCH; i++) {
    const click = {
      clickId: `${__VU}-${__ITER}-${i}`,
      userId: `user-${Math.floor(Math.random() * 200)}`,
      adId: Math.random() < HOT ? 'ad-viral' : `ad-${Math.floor(Math.random() * 20)}`,
      eventTime,
    };
    clicks.push(click);
    if (Math.random() < DUPLICATE) clicks.push(click);
  }
  const res = postJson(`/clicks?topic=${TOPIC}`, clicks, 'clicks');
  if (check(res, { 'clicks accepted': r => r.status === 200 })) clicksSent.add(clicks.length);
}
