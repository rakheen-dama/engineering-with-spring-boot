import http from 'k6/http';

export const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
export const STRATEGY = __ENV.STRATEGY || 'queued';
export const ACCOUNT = parseInt(__ENV.ACCOUNT || '1', 10);

/** POST /exports. `timeout` plays the load balancer: past it, the caller gives up. */
export function submitExport(pages, { key, timeout = '60s', pageMillis } = {}) {
  const body = { accountId: ACCOUNT, pages };
  if (pageMillis !== undefined) body.pageMillis = pageMillis;
  const headers = { 'Content-Type': 'application/json' };
  if (key) headers['Idempotency-Key'] = key;
  return http.post(`${BASE_URL}/exports?strategy=${STRATEGY}`, JSON.stringify(body),
    { headers, timeout, tags: { name: 'export' }, responseCallback: http.expectedStatuses(200, 202, 503) });
}
