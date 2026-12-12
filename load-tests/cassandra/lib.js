import http from 'k6/http';
import exec from 'k6/execution';
import { Counter } from 'k6/metrics';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const DURATION = __ENV.DURATION || '20s';
export const STRATEGY = __ENV.STRATEGY;
export const VUS = parseInt(__ENV.VUS || '8', 10);
export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];

const JSON_HEADERS = { 'Content-Type': 'application/json' };
const TEXT_HEADERS = { 'Content-Type': 'text/plain' };

export function postJson(path, body, name, timeout) {
  return http.post(`${BASE}${path}`, JSON.stringify(body), { tags: { name }, headers: JSON_HEADERS, timeout: timeout || '60s' });
}

export function putText(path, body, name) {
  return http.put(`${BASE}${path}`, body, { tags: { name }, headers: TEXT_HEADERS });
}

export function post(path, name, timeout) {
  return http.post(`${BASE}${path}`, null, { tags: { name }, timeout: timeout || '60s' });
}

export function get(path, name) {
  return http.get(`${BASE}${path}`, { tags: { name } });
}

/** A fresh positive 53-bit id (JavaScript numbers are exact up to 2^53). */
export function freshId() {
  return Math.floor(Math.random() * 2 ** 52) + 1;
}

/**
 * A closed-loop scenario: VUS virtual users, each sending its next request as soon as the last is answered. When
 * DURATION ends, requests in flight may finish (up to 120 s, the longest request timeout here): an interrupted
 * request would go on running in the app and overlap the next run. Those last requests count, so a run's
 * iterations can exceed what fit in DURATION by at most one per user.
 */
export function closedLoop() {
  return { load: { executor: 'constant-vus', vus: VUS, duration: DURATION, gracefulStop: '120s' } };
}

const UNIT = { ms: 1, s: 1000, m: 60000, h: 3600000 };
const WINDOW_MS = [...DURATION.matchAll(/(\d+)(ms|s|m|h)/g)].reduce((t, [, n, u]) => t + n * UNIT[u], 0);

/** Work that completed inside DURATION; measure.sh divides these, not k6's iterations, by DURATION. */
export const doneInWindow = new Counter('done_in_window');

/** True while the scenario's DURATION hasn't ended: what finishes during the drain isn't counted as throughput. */
export function inWindow() {
  return Date.now() <= exec.scenario.startTime + WINDOW_MS;
}
