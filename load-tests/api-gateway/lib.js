import http from 'k6/http';

export const GATEWAY = __ENV.GATEWAY_URL || 'http://localhost:8080';      // one gateway (bootRun)
export const LOAD_BALANCER = __ENV.LB_URL || 'http://localhost:8090';     // nginx in front of 8080 and 8081
export const DURATION = __ENV.DURATION || '30s';
export const STRATEGY = __ENV.STRATEGY;
export const SUMMARY = ['med', 'p(95)', 'p(99)', 'max'];

/** What each stand-in backend received: the gateway's effect, seen from behind it. */
export function backends() {
  return http.get(`${GATEWAY}/backends`).json();
}

export function resetBackends() {
  http.del(`${GATEWAY}/backends`);
}
