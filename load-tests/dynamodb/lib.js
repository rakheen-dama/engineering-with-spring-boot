import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '20s';
export const STRATEGY = __ENV.STRATEGY;
export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];

export function postJson(path, body, name) {
  return http.post(`${BASE}${path}`, JSON.stringify(body), { tags: { name }, headers: { 'Content-Type': 'application/json' } });
}

export function get(path, name) {
  return http.get(`${BASE}${path}`, { tags: { name } });
}

/** What DynamoDB charged for the request, as the app reports it. */
export function capacity(res) {
  return parseFloat(res.headers['X-Consumed-Capacity'] || '0');
}

export function scanned(res) {
  return parseInt(res.headers['X-Scanned-Count'] || '0', 10);
}
