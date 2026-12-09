import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '30s';
export const STRATEGY = __ENV.STRATEGY;
export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];

export function get(path, name) {
  return http.get(`${BASE}${path}`, { tags: { name } });
}

/** Today 00:00 UTC, as the capstone's reset replays the month up to it. */
export function todayUtc() {
  const d = new Date();
  d.setUTCHours(0, 0, 0, 0);
  return d;
}
