// Every episode's search, one strategy at a time, at a fixed arrival rate. Each request picks a different query
// vector (one of the 100), so nothing is served from a warm result. Compare req/s and p99 between the strategies
// of one SEARCH. Recall and index sizes come from measure.sh, which asks the app's /recall endpoints.
//
//   k6 run -e SEARCH=nearest -e STRATEGY=exact load-tests/vector-databases/search.js
//   k6 run -e SEARCH=nearest -e STRATEGY=hnsw  load-tests/vector-databases/search.js
//   SEARCH: catalog (1, 6), nearest (2), shape (3), ivf (4), filtered (5), compact (9), duplicates (9b), qdrant (10)
import { check } from 'k6';
import { get, DURATION, STRATEGY, SUMMARY } from './lib.js';

const SEARCH = __ENV.SEARCH;
const ASKS = ['somewhere cozy for my kitten to nap', 'sneakers for jogging', 'a comfy couch',
              'a skillet for cooking eggs', 'a planter for my succulents', 'AH-9623', 'shades that cut glare at the beach'];
const qid = (i) => 1 + (i % 100);
// Episode 5 and 10: a seller whose points are 50 clusters away from the query's (query qid is in cluster qid*37 % 100).
const farSeller = (i) => 300 + ((qid(i) * 37) % 100 + 50) % 100;

const PATHS = {
  catalog: (i) => `/catalog/search?strategy=${STRATEGY}&q=${encodeURIComponent(ASKS[i % ASKS.length])}`,
  nearest: (i) => `/points/nearest?strategy=${STRATEGY}&qid=${qid(i)}`,
  shape: (i) => `/points/shape?strategy=${STRATEGY}&qid=${qid(i)}`,
  ivf: (i) => `/points/ivf/nearest?strategy=${STRATEGY}&qid=${qid(i)}`,
  filtered: (i) => `/points/filtered?strategy=${STRATEGY}&qid=${qid(i)}&seller=${farSeller(i)}`,
  compact: (i) => `/points/compact?strategy=${STRATEGY}&qid=${qid(i)}`,
  duplicates: (i) => `/points/duplicates?strategy=${STRATEGY}&qid=${qid(i)}`,
  qdrant: (i) => `/qdrant/nearest?strategy=${STRATEGY}&qid=${qid(i)}&seller=${farSeller(i)}`,
};
if (!PATHS[SEARCH]) throw new Error(`SEARCH must be one of ${Object.keys(PATHS)}, not ${SEARCH}`);

export const options = {
  scenarios: {
    searchers: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '100', 10), timeUnit: '1s',
                 duration: DURATION, preAllocatedVUs: 50, maxVUs: 500 },
  },
  summaryTrendStats: SUMMARY,
  thresholds: { 'http_req_duration{name:search}': ['max>=0'] },
};

export default function () {
  const res = get(PATHS[SEARCH](Math.floor(Math.random() * 1e6)), 'search');
  check(res, { 'ok': (r) => r.status === 200 });
}
