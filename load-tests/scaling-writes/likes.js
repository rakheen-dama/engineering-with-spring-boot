// Steady load: likes and views at a fixed arrival rate, against one strategy.
//
//   ./gradlew :engineering-patterns:scaling-writes:bootRun       (in another terminal)
//   k6 run -e STRATEGY=naive load-tests/scaling-writes/likes.js
//   k6 run -e STRATEGY=batch-log -e RATE=2000 -e DURATION=60s load-tests/scaling-writes/likes.js
//
// Strategies: naive, split, queued, batch-memory, batch-log, shed, hot-split.
// Reports latency (p95/p99) per request kind, what was accepted / refused / failed, and at the
// end what Postgres actually counted. measure.sh adds WAL bytes and row writes per event.
import { createPosts, like, view, reportCounts } from './lib.js';

const RATE = parseInt(__ENV.RATE || '1000', 10);
const DURATION = __ENV.DURATION || '30s';
const POSTS = parseInt(__ENV.POSTS || '100', 10);

export const options = {
  scenarios: {
    steady: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 200,
      maxVUs: 2000,
    },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:like}': ['max>=0'], 'http_req_duration{name:view}': ['max>=0'] },
};

export function setup() {
  return { posts: createPosts(POSTS) };
}

export default function (data) {
  const post = data.posts[Math.floor(Math.random() * data.posts.length)];
  if (__ITER % 2 === 0) like(post);
  else view(post);
}

export function teardown(data) {
  reportCounts(data.posts, 60);
}
