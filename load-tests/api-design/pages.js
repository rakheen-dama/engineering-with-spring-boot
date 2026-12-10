// Episode 1: deep pages. Each iteration fetches one random page between depth 8,000 and 10,000 of venue 1's
// 10,000+ events. offset pays for the rows it skips; cursor starts at the bookmark.
//   k6 run -e STRATEGY=offset load-tests/api-design/pages.js
import http from 'k6/http';
import { check } from 'k6';
import { BASE, STRATEGY, scenario, token } from './lib.js';

const VENUE = 1;
const EVENTS = 10_000;
const PAGE = 50;

export const options = {
  scenarios: scenario(),
  setupTimeout: '5m',
  thresholds: { 'http_req_duration{name:page}': ['max>=0'], checks: ['rate>0.99'] },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  // Venue 1 needs 10,000 events. manager-a manages it; create what is missing, a batch at a time.
  const first = http.get(`${BASE}/events?strategy=offset&venueId=${VENUE}&offset=${EVENTS - 1}&limit=1`).json('items');
  if (first.length === 0) {
    const auth = { headers: { Authorization: `Bearer ${token('manager-a')}`, 'Content-Type': 'application/json' } };
    const body = JSON.stringify({ name: 'Load-test event', startsAt: '2027-09-01T20:00:00+02:00' });
    for (let i = 0; i < EVENTS; i += 100) {
      http.batch(Array.from({ length: 100 }, () => ['POST', `${BASE}/venues/${VENUE}/events`, body, auth]));
    }
  }
  // Bookmarks for the deep pages: what a client would hold after walking there.
  const pages = [];
  let next = `limit=${PAGE}`;
  for (let seen = 0; next && seen < EVENTS; seen += PAGE) {
    if (seen >= 8_000) pages.push(STRATEGY === 'cursor' ? next : `offset=${seen}&limit=${PAGE}`);
    const page = http.get(`${BASE}/events?strategy=cursor&venueId=${VENUE}&${next}`).json();
    next = page.next;
  }
  return { pages };
}

export default function ({ pages }) {
  const page = pages[Math.floor(Math.random() * pages.length)];
  const reply = http.get(`${BASE}/events?strategy=${STRATEGY}&venueId=${VENUE}&${page}`, { tags: { name: 'page' } });
  check(reply, { '200 with a full page': (r) => r.status === 200 && r.json('items').length === PAGE });
}
