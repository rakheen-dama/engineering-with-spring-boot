import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

export function post(path, body, name) {
  return http.post(`${BASE}${path}`, body === undefined ? null : JSON.stringify(body),
    Object.assign({ tags: { name } }, JSON_HEADERS));
}

export function getJson(path) {
  return http.get(`${BASE}${path}`).json();
}
