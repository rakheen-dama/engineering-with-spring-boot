// Exploratory API probes (QA run 2026-12-17, local). Edge inputs, cross-tenant access, double submits, gateway
// surface. Prints one line per probe: OK when the answer is what a careful API should give, FINDING otherwise.
//   BASE_URL=http://localhost:31100 node qa/exploratory/api-probes.mjs
// Needs a running app. Creates endpoints and orders in acct_qa_x and acct_qa_y (and disables them at the end).

const BASE = process.env.BASE_URL ?? "http://localhost:31100";
const results = [];

async function call(method, path, body, headers = {}) {
  const init = { method, headers: { ...headers } };
  if (body !== undefined) {
    init.body = typeof body === "string" ? body : JSON.stringify(body);
    init.headers["content-type"] ??= "application/json";
  }
  const r = await fetch(BASE + path, init);
  const text = await r.text();
  let json;
  try { json = JSON.parse(text); } catch { json = undefined; }
  return { status: r.status, text, json, trace: r.headers.get("x-trace-id"), type: r.headers.get("content-type") };
}

function check(name, res, ok, note = "") {
  const line = `${ok ? "OK     " : "FINDING"} ${name} -> ${res.status} ${res.type ?? ""} trace=${res.trace ?? "-"} ${note}`;
  results.push({ name, ok, status: res.status, trace: res.trace, body: res.text.slice(0, 300) });
  console.log(line + (ok ? "" : `\n          body: ${res.text.slice(0, 300)}`));
}

const isProblem = (r) => (r.type ?? "").includes("application/problem+json");
const clientError = (r) => r.status >= 400 && r.status < 500 && isProblem(r);

const X = "acct_qa_x", Y = "acct_qa_y";
const demoUrl = async () => (await call("GET", "/api/meta")).json;

// ── Endpoint registration: edge inputs ───────────────────────────────────────────────────────────────────────
const bad = [
  ["empty url", { url: "", eventTypes: ["order.created"] }],
  ["ftp url", { url: "ftp://example.com/x", eventTypes: ["order.created"] }],
  ["javascript url", { url: "javascript:alert(1)", eventTypes: ["order.created"] }],
  ["url 3000 chars", { url: "https://example.com/" + "a".repeat(3000), eventTypes: ["order.created"] }],
  ["unknown event type", { url: "https://example.com/h", eventTypes: ["order.refunded"] }],
  ["no event types", { url: "https://example.com/h", eventTypes: [] }],
  ["missing body fields", {}],
  ["loopback 127.0.0.1", { url: "http://127.0.0.1:31100/api/meta", eventTypes: ["order.created"] }],
  ["localhost", { url: "http://localhost:31100/", eventTypes: ["order.created"] }],
  ["ipv6 loopback", { url: "http://[::1]/", eventTypes: ["order.created"] }],
  ["0.0.0.0", { url: "http://0.0.0.0/", eventTypes: ["order.created"] }],
  ["decimal loopback 2130706433", { url: "http://2130706433/", eventTypes: ["order.created"] }],
  ["hex loopback 0x7f000001", { url: "http://0x7f000001/", eventTypes: ["order.created"] }],
  ["ipv4-mapped ipv6 metadata", { url: "http://[::ffff:169.254.169.254]/", eventTypes: ["order.created"] }],
  ["private 10.x", { url: "http://10.0.0.1/", eventTypes: ["order.created"] }],
  ["compose service name postgres", { url: "http://postgres:5432/", eventTypes: ["order.created"] }],
  ["compose service name delivery-service", { url: "http://delivery-service:8080/actuator", eventTypes: ["order.created"] }],
  ["userinfo trick", { url: "http://example.com@127.0.0.1/", eventTypes: ["order.created"] }],
];
for (const [name, body] of bad) {
  const r = await call("POST", `/api/accounts/${X}/endpoints`, body);
  check(`register: ${name}`, r, clientError(r) && r.status !== 201);
}
{
  const r = await call("POST", `/api/accounts/${X}/endpoints`, "{not json");
  check("register: malformed JSON", r, clientError(r));
}
{
  const r = await call("POST", `/api/accounts/${X}/endpoints`, { url: "https://example.com/h", eventTypes: ["order.created"] }, { "content-type": "text/plain" });
  check("register: wrong content type", r, clientError(r));
}

// ── Account ids ──────────────────────────────────────────────────────────────────────────────────────────────
for (const acct of ["ACCT_UPPER", "acct_", "acct_" + "a".repeat(60), "acct_x%2F..%2Facct_y", "acct_x'or'1"]) {
  const r = await call("GET", `/api/accounts/${acct}/endpoints`);
  check(`account id "${acct.slice(0, 30)}"`, r, clientError(r));
}

// ── Orders: edge inputs and state transitions ────────────────────────────────────────────────────────────────
for (const [name, body] of [["negative amount", { amountCents: -1 }], ["string amount", { amountCents: "abc" }],
  ["huge amount", { amountCents: 1e20 }], ["fraction", { amountCents: 1.5 }], ["empty body", {}]]) {
  const r = await call("POST", `/api/accounts/${X}/orders`, body);
  check(`order: ${name}`, r, clientError(r));
}
const order = (await call("POST", `/api/accounts/${X}/orders`, { amountCents: 100 })).json;
{
  const r = await call("POST", `/api/accounts/${X}/orders/${order.id}/ship`);
  check("order: ship before pay", r, clientError(r) && r.status === 409);
}
await call("POST", `/api/accounts/${X}/orders/${order.id}/pay`);
{
  const r = await call("POST", `/api/accounts/${X}/orders/${order.id}/pay`);
  check("order: pay twice", r, (r.status === 409 && isProblem(r)) || r.status === 200, r.status === 200 ? "(idempotent)" : "");
}
{
  const r = await call("GET", `/api/accounts/${X}/orders/not-a-uuid`);
  check("order: malformed id", r, clientError(r));
}
{
  const r = await call("GET", `/api/accounts/${X}/orders/00000000-0000-0000-0000-000000000000`);
  check("order: unknown id", r, r.status === 404 && isProblem(r));
}
{
  const r = await call("GET", `/api/accounts/${Y}/orders/${order.id}`);
  check("order: other tenant reads it", r, r.status === 404);
}
{
  const r = await call("POST", `/api/accounts/${Y}/orders/${order.id}/ship`);
  check("order: other tenant ships it", r, r.status === 404);
}
{
  const big = { amountCents: 1, pad: "x".repeat(5_000_000) };
  const r = await call("POST", `/api/accounts/${X}/orders`, big);
  check("order: 5 MB body", r, r.status === 413 || r.status === 400 || r.status === 201, "(201 = extra field ignored)");
}

// ── Double submit: two orders at once is fine (no idempotency key); concurrent pay must not double-version ──
{
  const o = (await call("POST", `/api/accounts/${X}/orders`, { amountCents: 7 })).json;
  const [a, b] = await Promise.all([call("POST", `/api/accounts/${X}/orders/${o.id}/pay`), call("POST", `/api/accounts/${X}/orders/${o.id}/pay`)]);
  const after = (await call("GET", `/api/accounts/${X}/orders/${o.id}`)).json;
  check("order: concurrent double pay", a, after.version === 2, `statuses ${a.status}/${b.status}, version ${after.version}`);
}

// ── Deliveries ───────────────────────────────────────────────────────────────────────────────────────────────
for (const [name, path] of [["non-numeric id", `/api/accounts/${X}/deliveries/abc`], ["unknown id", `/api/accounts/${X}/deliveries/999999999`],
  ["limit 0", `/api/accounts/${X}/deliveries?limit=0`], ["limit 10000", `/api/accounts/${X}/deliveries?limit=10000`],
  ["bad status filter", `/api/accounts/${X}/deliveries?status=BOGUS`], ["bad before", `/api/accounts/${X}/deliveries?before=abc`]]) {
  const r = await call("GET", path);
  check(`deliveries: ${name}`, r, clientError(r));
}
{
  const r = await call("POST", `/api/accounts/${X}/deliveries/999999999/replay`);
  check("deliveries: replay unknown", r, r.status === 404 && isProblem(r));
}

// ── Cross-tenant on endpoints and deliveries (uses acct_demo's data if any) ─────────────────────────────────
const demoEndpoints = (await call("GET", "/api/accounts/acct_demo/endpoints")).json ?? [];
if (demoEndpoints.length) {
  const id = demoEndpoints[0].id;
  for (const [m, p] of [["GET", `/api/accounts/${Y}/endpoints/${id}`], ["POST", `/api/accounts/${Y}/endpoints/${id}/disable`],
    ["POST", `/api/accounts/${Y}/endpoints/${id}/rotate-secret`], ["POST", `/api/accounts/${Y}/endpoints/${id}/verify`]]) {
    const r = await call(m, p);
    check(`cross-tenant ${m} ${p.split("/").slice(-1)[0]} endpoint`, r, r.status === 404);
  }
  const page = (await call("GET", "/api/accounts/acct_demo/deliveries?limit=5")).json;
  if (page?.items?.length) {
    const d = page.items[0].id;
    const g = await call("GET", `/api/accounts/${Y}/deliveries/${d}`);
    check("cross-tenant GET delivery", g, g.status === 404);
    const r = await call("POST", `/api/accounts/${Y}/deliveries/${d}/replay`);
    check("cross-tenant replay delivery", r, r.status === 404);
  }
  const r = await call("GET", `/api/accounts/${Y}/deliveries?endpointId=${id}`);
  check("cross-tenant filter by other's endpoint", r, r.status === 200 && r.json.items.length === 0);
}

// ── Gateway surface ──────────────────────────────────────────────────────────────────────────────────────────
for (const p of ["/api/internal/endpoints", "/actuator/env", "/actuator/heapdump", "/api/../actuator/env", "/api/%2e%2e/actuator/env",
  "/api/accounts/acct_demo/../../actuator/env", "/api/demo-merchant/../hooks/shop", "/api/orders/actuator/env"]) {
  const r = await call("GET", p);
  const leaks = r.status === 200 && /propertySources|activeProfiles|"password"/i.test(r.text);
  check(`gateway: GET ${p}`, r, !leaks && (r.status === 404 || r.status === 400 || r.status === 403 || (r.status === 200 && (r.type ?? "").includes("text/html"))),
    r.status === 200 ? "(200: SPA fallback?)" : "");
}
{
  const r = await call("GET", "/api/does-not-exist");
  check("gateway: unknown /api path", r, r.status === 404 && isProblem(r));
}

// ── Demo merchant admin: edge inputs ─────────────────────────────────────────────────────────────────────────
for (const [name, path, body] of [
  ["status 99", "/api/demo-merchant/hooks/qa/behaviour", { rules: [{ action: "fail", status: 99 }], refuseChallenge: false }],
  ["status 700", "/api/demo-merchant/hooks/qa/behaviour", { rules: [{ action: "fail", status: 700 }], refuseChallenge: false }],
  ["times -1", "/api/demo-merchant/hooks/qa/behaviour", { rules: [{ action: "fail", status: 500, times: -1 }], refuseChallenge: false }],
  ["unknown action", "/api/demo-merchant/hooks/qa/behaviour", { rules: [{ action: "explode" }], refuseChallenge: false }],
  ["hook name with slash", "/api/demo-merchant/hooks/a%2Fb/behaviour", { rules: [], refuseChallenge: false }],
  ["hook name 300 chars", `/api/demo-merchant/hooks/${"h".repeat(300)}/behaviour`, { rules: [], refuseChallenge: false }],
  ["secret not whsec_", "/api/demo-merchant/hooks/qa/secrets", { secrets: ["hello"] }],
]) {
  const r = await call("PUT", path, body);
  check(`merchant: ${name}`, r, clientError(r));
}

// ── Clean up the probe accounts' endpoints ───────────────────────────────────────────────────────────────────
for (const a of [X, Y]) {
  for (const e of (await call("GET", `/api/accounts/${a}/endpoints`)).json ?? []) {
    if (e.status !== "DISABLED") await call("POST", `/api/accounts/${a}/endpoints/${e.id}/disable`);
  }
}

const findings = results.filter((r) => !r.ok);
console.log(`\n${results.length} probes, ${findings.length} findings`);
if (process.env.OUT) (await import("node:fs")).writeFileSync(process.env.OUT, JSON.stringify(results, null, 2));
