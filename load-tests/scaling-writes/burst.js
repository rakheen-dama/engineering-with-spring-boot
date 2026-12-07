// Black Friday: normal load, then 4x for 30 s, then back to normal (episode 3).
//
//   k6 run -e STRATEGY=split  load-tests/scaling-writes/burst.js     # likes fail once the pool runs dry
//   k6 run -e STRATEGY=queued load-tests/scaling-writes/burst.js     # accepted, counted a little later
import { createPosts, like, reportCounts } from './lib.js';

const BASE_RATE = parseInt(__ENV.BASE_RATE || '500', 10);
const POSTS = parseInt(__ENV.POSTS || '100', 10);

export const options = {
  scenarios: {
    burst: {
      executor: 'ramping-arrival-rate',
      startRate: BASE_RATE,
      timeUnit: '1s',
      preAllocatedVUs: 500,
      maxVUs: 5000,
      stages: [
        { target: BASE_RATE, duration: '20s' },
        { target: BASE_RATE * 4, duration: '5s' },
        { target: BASE_RATE * 4, duration: '30s' },
        { target: BASE_RATE, duration: '5s' },
        { target: BASE_RATE, duration: '20s' },
      ],
    },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:like}': ['max>=0'] },
};

export function setup() {
  return { posts: createPosts(POSTS) };
}

export default function (data) {
  like(data.posts[Math.floor(Math.random() * data.posts.length)]);
}

export function teardown(data) {
  reportCounts(data.posts, 120);
}
