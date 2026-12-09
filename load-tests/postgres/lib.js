import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '30s';
export const STRATEGY = __ENV.STRATEGY;
export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];

export function get(path, name) {
  return http.get(`${BASE}${path}`, { tags: { name } });
}

export function post(path, name) {
  return http.post(`${BASE}${path}`, null, { tags: { name } });
}
