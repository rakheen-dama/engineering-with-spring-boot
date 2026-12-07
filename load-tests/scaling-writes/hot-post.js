// A viral post (episode 8): 90% of likes on one post, the rest spread over 100 others.
// Compare the consumer lag per partition (kafka-consumer-groups.sh, or the topic's end offsets)
// for batch-log and hot-split.
//
//   k6 run -e STRATEGY=batch-log load-tests/scaling-writes/hot-post.js
//   k6 run -e STRATEGY=hot-split load-tests/scaling-writes/hot-post.js
import { createPosts, like, reportCounts } from './lib.js';

const RATE = parseInt(__ENV.RATE || '2000', 10);
const DURATION = __ENV.DURATION || '30s';

export const options = {
  scenarios: {
    viral: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 300,
      maxVUs: 3000,
    },
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { 'http_req_duration{name:like}': ['max>=0'] },
};

export function setup() {
  const posts = createPosts(101);
  return { hot: posts[0], cold: posts.slice(1), all: posts };
}

export default function (data) {
  if (Math.random() < 0.9) like(data.hot);
  else like(data.cold[Math.floor(Math.random() * data.cold.length)]);
}

export function teardown(data) {
  reportCounts(data.all, 120);
}
