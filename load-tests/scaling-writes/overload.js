// Sustained overload (episode 5): cap the consumer at DRAIN events/s with the demo throttle,
// offer 3x that for a minute, and watch the backlog.
//
//   k6 run -e STRATEGY=batch-log load-tests/scaling-writes/overload.js   # backlog grows all minute
//   k6 run -e STRATEGY=shed      load-tests/scaling-writes/overload.js   # backlog flat; views shed, then 429s
import http from 'k6/http';
import { sleep } from 'k6';
import { Trend } from 'k6/metrics';
import { BASE_URL, STRATEGY, createPosts, like, view, reportCounts } from './lib.js';

const DRAIN = parseInt(__ENV.DRAIN || '500', 10);
const DURATION = __ENV.DURATION || '60s';
const POSTS = parseInt(__ENV.POSTS || '100', 10);
const TOPIC = { 'batch-log': 'engagement.batch-log', shed: 'engagement.shed', 'hot-split': 'engagement.hot-split' }[STRATEGY];

const backlog = new Trend('backlog_events');

export const options = {
  scenarios: {
    load: {
      executor: 'constant-arrival-rate',
      exec: 'load',
      rate: DRAIN * 3,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 300,
      maxVUs: 3000,
    },
    watch: { executor: 'constant-vus', exec: 'watch', vus: 1, duration: DURATION },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:like}': ['max>=0'] },
};

export function setup() {
  if (!TOPIC) throw new Error(`overload.js needs a queued strategy (batch-log, shed, hot-split), not ${STRATEGY}`);
  http.put(`${BASE_URL}/demo/throttle?eventsPerSecond=${DRAIN}`);
  return { posts: createPosts(POSTS) };
}

export function load(data) {
  const post = data.posts[Math.floor(Math.random() * data.posts.length)];
  if (__ITER % 2 === 0) like(post);
  else view(post);
}

export function watch() {
  backlog.add(http.get(`${BASE_URL}/demo/lag?topic=${TOPIC}`, { tags: { name: 'lag' } }).json('events'));
  sleep(0.25);
}

export function teardown(data) {
  http.del(`${BASE_URL}/demo/throttle`);
  reportCounts(data.posts, 300);
}
