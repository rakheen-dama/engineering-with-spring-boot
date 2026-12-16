// Readers scrolling a region's feed through the gateway: each iteration reads DEPTH pages of LIMIT articles,
// following `next`. Used by measure.py; on its own:
//   k6 run -e VUS=8 -e DURATION=20s load-tests/news-aggregator/feed.js
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE || 'http://localhost:8500';
const REGION = __ENV.REGION || 'BENCH';
const DEPTH = parseInt(__ENV.DEPTH || '3');
const LIMIT = parseInt(__ENV.LIMIT || '20');

export const options = {
  vus: parseInt(__ENV.VUS || '8'),
  duration: __ENV.DURATION || '20s',
  summaryTrendStats: ['avg', 'p(50)', 'p(99)', 'max'],
};

export default function () {
  let cursor = null;
  for (let page = 1; page <= DEPTH; page++) {
    const url = `${BASE}/feed?region=${REGION}&limit=${LIMIT}` + (cursor ? `&cursor=${encodeURIComponent(cursor)}` : '');
    const res = http.get(url);
    check(res, { 'status 200': (r) => r.status === 200 });
    if (res.status !== 200) {
      return;
    }
    cursor = res.json('next');
    if (!cursor) {
      return;
    }
  }
}

export function handleSummary(data) {
  return __ENV.SUMMARY ? { [__ENV.SUMMARY]: JSON.stringify(data) } : {};
}
