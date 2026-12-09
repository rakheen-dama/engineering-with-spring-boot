import http from 'k6/http';
import exec from 'k6/execution';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '30s';
export const STRATEGY = __ENV.STRATEGY;
export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];

export function get(path, name) {
  return http.get(`${BASE}${path}`, { tags: { name } });
}

/**
 * For setup(): a preparation request that must succeed. If it doesn't, the run stops, rather than measuring a
 * half-prepared dataset (a reload whose rollup refresh failed still answers every chart).
 */
export function prepared(res, what) {
  if (res.status !== 200) {
    exec.test.abort(`${what} failed: HTTP ${res.status} ${res.body}`);
  }
  return res;
}
