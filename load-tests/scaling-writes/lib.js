// Shared helpers for the scaling-writes k6 scripts.
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter } from 'k6/metrics';

export const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
export const STRATEGY = __ENV.STRATEGY || 'split';
const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

// What the app answered, by kind. "accepted" = 200 STORED or 202 ACCEPTED.
export const acceptedLikes = new Counter('likes_accepted');
export const refusedLikes = new Counter('likes_refused_429');
export const failedLikes = new Counter('likes_failed');
export const acceptedViews = new Counter('views_accepted');
export const shedViews = new Counter('views_shed');
export const failedViews = new Counter('views_failed');

export function createPosts(count) {
  const ids = [];
  for (let i = 0; i < count; i++) {
    const res = http.post(`${BASE_URL}/posts`, JSON.stringify({ userId: i, content: 'k6 post '.repeat(120) }), JSON_HEADERS);
    if (res.status !== 201) throw new Error(`could not create post: ${res.status} ${res.body}`);
    ids.push(res.json('id'));
  }
  return ids;
}

export function like(postId) {
  const res = http.post(`${BASE_URL}/posts/${postId}/likes?strategy=${STRATEGY}`, null, { tags: { name: 'like' } });
  if (res.status === 200 || res.status === 202) acceptedLikes.add(1);
  else if (res.status === 429) refusedLikes.add(1);
  else failedLikes.add(1);
}

export function view(postId) {
  const res = http.post(`${BASE_URL}/posts/${postId}/views?strategy=${STRATEGY}`, null, { tags: { name: 'view' } });
  if (res.status === 202 && res.json('result') === 'SHED') shedViews.add(1);
  else if (res.status === 200 || res.status === 202) acceptedViews.add(1);
  else failedViews.add(1);
}

// Waits (up to waitSeconds) until the counts have not moved for 5 s, then logs what Postgres
// holds. Compare with likes_accepted / views_accepted in the summary.
export function reportCounts(postIds, waitSeconds) {
  let previous = -1;
  let unchanged = 0;
  let totals = { likes: 0, views: 0 };
  for (let i = 0; i < waitSeconds && unchanged < 5; i++) {
    totals = { likes: 0, views: 0 };
    for (const id of postIds) {
      const res = http.get(`${BASE_URL}/posts/${id}?strategy=${STRATEGY}`, { tags: { name: 'count' } });
      totals.likes += res.json('likes');
      totals.views += res.json('views');
    }
    unchanged = totals.likes + totals.views === previous ? unchanged + 1 : 0;
    previous = totals.likes + totals.views;
    sleep(1);
  }
  console.log(`[${STRATEGY}] counted in Postgres: ${totals.likes} likes, ${totals.views} views`);
}
