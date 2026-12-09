import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '30s';
export const TOPIC = __ENV.TOPIC || 'clicks';

export function postJson(path, body, name) {
  return http.post(`${BASE}${path}`, JSON.stringify(body),
    { tags: { name }, headers: { 'Content-Type': 'application/json' } });
}
