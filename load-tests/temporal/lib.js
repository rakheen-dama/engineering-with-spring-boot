import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '30s';
export const STRATEGY = __ENV.STRATEGY;

export function request(method, path, body, name) {
  return http.request(method, `${BASE}${path}`, body === undefined ? null : body,
    { tags: { name }, headers: { 'Content-Type': 'application/json' } });
}

export function getJson(path) {
  return http.get(`${BASE}${path}`).json();
}

export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];
