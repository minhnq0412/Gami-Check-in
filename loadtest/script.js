import http from 'k6/http';
import { check, fail } from 'k6';
import exec from 'k6/execution';

// Users are created through the public API in setup(): no direct database seeding, no self-signed tokens.
const BASE = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const SCENARIO = __ENV.SCENARIO;
const VUS = Number(__ENV.VUS || 64);
const DURATION = __ENV.DURATION || '30s';
const USERS = Number(__ENV.USERS || 2000);
const PASSWORD = 'LoadTest123';

const closedLoad = { executor: 'constant-vus', vus: VUS, duration: DURATION };
const scenarios = {
  me: closedLoad,
  status: closedLoad,
  history: closedLoad,
  deduct: closedLoad,
  mixed: closedLoad,
  // One check-in per user per day, so every iteration takes a different user.
  checkin: { executor: 'shared-iterations', vus: VUS, iterations: USERS, maxDuration: '5m' },
};

export const options = {
  scenarios: { [SCENARIO]: scenarios[SCENARIO] },
  setupTimeout: '10m',
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  // Sub-metrics filtered by scenario, so the BCrypt-heavy register/login calls of setup() are left out.
  thresholds: {
    http_req_failed: ['rate<0.01'],
    [`http_reqs{scenario:${SCENARIO}}`]: [],
    [`http_req_duration{scenario:${SCENARIO}}`]: [],
  },
};

const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

// 422 (insufficient points, already checked in) is a valid business answer, not a failed request.
http.setResponseCallback(http.expectedStatuses(200, 201, 422));

function postAll(path, bodies) {
  return http.batch(bodies.map((b) => ['POST', `${BASE}${path}`, JSON.stringify(b), JSON_HEADERS]));
}

export function setup() {
  // Run-unique prefix, so repeated runs do not collide on usernames.
  const prefix = `lt${Date.now().toString(36)}`;
  const tokens = [];
  for (let from = 0; from < USERS; from += 50) {
    const creds = [];
    for (let i = from; i < Math.min(from + 50, USERS); i++) {
      creds.push({ username: `${prefix}_${i}`, password: PASSWORD });
    }
    postAll('/api/v1/auth/register', creds.map((c) => ({ ...c, fullName: 'Load Test' })))
      .forEach((r) => r.status === 201 || fail(`register failed: ${r.status} ${r.body}`));
    postAll('/api/v1/auth/login', creds).forEach((r) => {
      if (r.status !== 200) fail(`login failed: ${r.status} ${r.body}`);
      tokens.push(r.json('accessToken'));
    });
  }
  if (SCENARIO === 'deduct' || SCENARIO === 'mixed' || SCENARIO === 'history') {
    // Give every user a balance and some history through the real check-in API.
    http.batch(tokens.map((t) => ['POST', `${BASE}/api/v1/checkins`, null, auth(t)]));
  }
  return { tokens };
}

function auth(token) {
  return { headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' } };
}

function pick(tokens) {
  return tokens[Math.floor(Math.random() * tokens.length)];
}

export default function (data) {
  const t = data.tokens;
  const actions = {
    me: () => http.get(`${BASE}/api/v1/users/me`, auth(pick(t))),
    status: () => http.get(`${BASE}/api/v1/checkins/status`, auth(pick(t))),
    history: () => http.get(`${BASE}/api/v1/points/history?page=0&size=20`, auth(pick(t))),
    deduct: () => {
      const p = auth(pick(t));
      p.headers['Idempotency-Key'] = `lt-${exec.vu.idInTest}-${exec.scenario.iterationInTest}-${Date.now()}`;
      // Balance comes from one check-in (1 point), so most deducts after the first hit INSUFFICIENT_POINTS.
      return http.post(`${BASE}/api/v1/points/deduct`, JSON.stringify({ amount: 1, reason: 'load test' }), p);
    },
    checkin: () => http.post(`${BASE}/api/v1/checkins`, null, auth(t[exec.scenario.iterationInTest])),
  };

  let res;
  if (SCENARIO === 'mixed') {
    const r = Math.random();
    res = r < 0.45 ? actions.status() : r < 0.80 ? actions.me() : r < 0.95 ? actions.history() : actions.deduct();
  } else {
    res = actions[SCENARIO]();
  }
  check(res, { 'expected status': (r) => [200, 201, 422].includes(r.status) });
}
