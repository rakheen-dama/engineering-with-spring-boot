import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://localhost:8080';
export const KEYCLOAK = __ENV.KEYCLOAK_URL || 'http://localhost:8180';
export const DURATION = __ENV.DURATION || '30s';
export const STRATEGY = __ENV.STRATEGY;
export const RATE = Number(__ENV.RATE || 100);

/** A fixed arrival rate, so a slow strategy shows up as latency and dropped iterations, not as fewer requests. */
export function scenario(rate = RATE) {
  return {
    load: {
      executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration: DURATION,
      preAllocatedVUs: 50, maxVUs: 400,
    },
  };
}

/** A test user's access token from the compose Keycloak (realm ewsb, every password is 'password'). */
export function token(username) {
  const reply = http.post(`${KEYCLOAK}/realms/ewsb/protocol/openid-connect/token`,
    { grant_type: 'password', client_id: 'ticketing-app', username, password: 'password' });
  if (reply.status !== 200) throw new Error(`Keycloak refused ${username}: ${reply.body}`);
  return reply.json('access_token');
}
