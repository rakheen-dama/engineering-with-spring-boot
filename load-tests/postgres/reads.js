// Episodes 2-5: the same read, with and without the index that serves it. Each request varies its input,
// so every one is a different lookup. Compare req/s and p99 between the strategies of one READ.
//
//   k6 run -e READ=latest -e STRATEGY=no-index  load-tests/postgres/reads.js
//   k6 run -e READ=latest -e STRATEGY=composite load-tests/postgres/reads.js
//   READ: latest (2), member (2b), search (3), videos (4), nearby (5)
import { check } from 'k6';
import { get, DURATION, STRATEGY, SUMMARY } from './lib.js';

const READ = __ENV.READ;
const WORDS = ['running', 'coffee', 'garden', 'music', 'travel', 'sunset', 'recipe', 'pizza'];
const TAGS = ['coding', 'food', 'travel'];

const PATHS = {
  latest: (i) => `/profiles/${1 + (i % 2000)}/posts?strategy=${STRATEGY}`,
  member: (i) => `/members?email=member${1 + (i % 20000)}@example.com&strategy=${STRATEGY}`,
  search: (i) => `/posts/search?q=${WORDS[i % WORDS.length]}&strategy=${STRATEGY}`,
  videos: (i) => `/posts/videos?hashtag=${TAGS[i % TAGS.length]}&strategy=${STRATEGY}`,
  nearby: (i) => `/posts/nearby?lat=${37.7749 + (i % 10) * 0.001}&lon=-122.4194&meters=5000&strategy=${STRATEGY}`,
};
if (!PATHS[READ]) throw new Error(`READ must be one of ${Object.keys(PATHS)}, not ${READ}`);

export const options = {
  scenarios: {
    readers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '200', 10), timeUnit: '1s',
               duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:read}': ['max>=0'] },
};

export default function () {
  const res = get(PATHS[READ](Math.floor(Math.random() * 1e6)), 'read');
  check(res, { 'ok': (r) => r.status === 200 });
}
