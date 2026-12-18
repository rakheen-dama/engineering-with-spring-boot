// Who may reach what: another merchant's things, the other role's paths, the other login's paths, forged headers,
// replays, odd paths, internal services through the gateway, and webhook addresses that point inwards.
import { request as raw } from "node:http";
import { SHOP_URL } from "../support/env.ts";
import { BASE_URL, DEMO_PK, Merchant, Staff, check, finish, http, secret, sleep, sql, until } from "./lib.mjs";

const demo = new Merchant(), shop = await Staff.in("demo"), other = await Staff.in("other"), operator = await Staff.in("operator");
const key = (await operator.call("POST", "/api/operator/merchants", { name: "QA Other" })).json, second = new Merchant(key.publishableKey, key.secretKey);
const expect = (what, r, ...statuses) => check(statuses.includes(r.status), what, `${r.status} ${r.code ?? r.text.slice(0, 80)}`);

const payment = await demo.create(), waiting = await demo.create();
await demo.charge(payment, await demo.token());
await until("its webhooks", 20, () => sql("webhooks", `SELECT count(*) n FROM deliveries d JOIN events e ON e.id = d.event_id WHERE payment_intent = '${payment}' AND status = 'delivered'`)[0].n === 2);
const delivery = sql("webhooks", `SELECT d.id, d.endpoint_id FROM deliveries d JOIN events e ON e.id = d.event_id WHERE payment_intent = '${payment}' LIMIT 1`)[0];

console.log("── another merchant's things");
expect("other: payment", await other.call("GET", `/api/payments/${payment}`), 404);
expect("other: cancel", await other.call("POST", `/api/payments/${waiting}/cancel`), 404);
expect("other: delivery", await other.call("GET", `/api/webhook-deliveries/${delivery.id}`), 404);
expect("other: delete endpoint", await other.call("DELETE", `/api/webhook-endpoints/${delivery.endpoint_id}`), 404);
for (const path of ["history", "webhooks"]) { const r = await other.call("GET", `/api/payments/${payment}/${path}`); check(r.status === 404 || (r.json.items.length === 0 && !(r.json.facts ?? []).length), `other: ${path}`, r.text.slice(0, 100)); }
{ const r = await other.call("GET", `/api/webhook-deliveries?endpointId=${delivery.endpoint_id}`); check(r.json?.items?.length === 0 || r.status >= 400, "other: the delivery log of demo's endpoint", r.text.slice(0, 100)); }
{ const cursor = (await shop.call("GET", "/api/payments?limit=1")).json.nextCursor, r = await other.call("GET", `/api/payments?cursor=${encodeURIComponent(cursor)}`); check(r.status === 200 && r.json.items.length === 0, "other: demo's cursor", r.text.slice(0, 100)); }
expect("second by API: payment", await second.get(payment), 404);
expect("second by API: cancel", await second.call("POST", `/v1/payment-intents/${waiting}/cancel`), 404);
expect("second by API: charge", await second.charge(waiting, await second.token()), 404);
expect("second by API: delete endpoint", await second.call("DELETE", `/v1/webhook-endpoints/${delivery.endpoint_id}`), 404);
{ const r = await second.call("GET", `/v1/payment-intents/${payment}/history`); check(r.status === 404 || (r.json.items.length === 0 && !(r.json.facts ?? []).length), "second by API: history", r.text.slice(0, 100)); }
check((await second.call("GET", "/v1/balance")).json.available.every((b) => b.amount === 0), "second by API: balance is its own");
check((await second.call("GET", "/v1/webhook-endpoints")).json.items.length === 0, "second by API: endpoints are its own");

console.log("── the other role, the other login");
for (const path of ["inquiries", "settlement-runs", "discrepancies", "ledger", "ledger/open-items", "ledger/journals"]) expect(`merchant: /api/operator/${path}`, await shop.call("GET", `/api/operator/${path}`), 403);
expect("merchant: onboard", await shop.call("POST", "/api/operator/merchants", { name: "x" }), 403);
expect("merchant: run settlement", await shop.call("POST", "/api/operator/settlement-runs", {}), 403);
expect("merchant: network's records", await shop.call("GET", "/api/demo/network/authorizations"), 403);
expect("merchant: shop's requests", await shop.call("GET", "/api/demo/shop/requests"), 403);
for (const path of ["payments", `payments/${payment}`, `payments/${payment}/history`, "balance", "developers", "webhook-endpoints", "webhook-deliveries"]) expect(`operator: /api/${path}`, await operator.call("GET", `/api/${path}`), 403);
expect("session on /v1", await shop.call("GET", `/v1/payment-intents/${payment}`), 401);
{ const s = demo.signed("GET", "/api/payments"); expect("signature on /api", await demo.send(s), 401); }
expect("secret key as a bearer", await http("GET", "/v1/balance", { headers: { Authorization: `Bearer ${demo.sk}` } }), 401);
expect("publishable key on a signed path", await http("GET", "/v1/balance", { headers: { Authorization: `Bearer ${DEMO_PK}` } }), 401);
expect("no CSRF token", await shop.call("POST", `/api/payments/${waiting}/cancel`, undefined, { "X-XSRF-TOKEN": "" }), 403);

console.log("── forged identity");
const forged = { "X-Merchant-Id": "m_demo", "X-User": "operator", "X-Caller-Token": secret("GATEWAY_TO_PAYMENTS_TOKEN"), "X-Forwarded-User": "operator", "X-Forwarded-Prefix": "/operator" };
expect("other with demo's X-Merchant-Id", await other.call("GET", `/api/payments/${payment}`, undefined, forged), 404);
expect("nobody with every header", await http("GET", "/api/payments", { headers: forged }), 401);
{ const s = second.signed("GET", `/v1/payment-intents/${payment}`); expect("second, signed, with demo's X-Merchant-Id", await http("GET", s.target, { headers: { ...s.headers, ...forged } }), 404); }
for (const header of ["X-HTTP-Method-Override", "X-Original-URL", "X-Rewrite-URL"]) { const r = await shop.call("GET", `/api/payments/${payment}`, undefined, { [header]: header.startsWith("X-HTTP") ? "DELETE" : "/api/operator/ledger" }); check(r.status === 200 && r.json.id === payment, header, r.status); }

console.log("── replays");
{
  const id = await demo.create(), s = demo.signed("POST", `/v1/payment-intents/${id}/transactions`, { paymentMethod: await demo.token() });
  const all = await Promise.all(Array.from({ length: 10 }, () => demo.send(s)));
  check(all.filter((r) => r.status === 201).length === 1 && all.filter((r) => r.code === "nonce-reused").length === 9, "one captured charge, 10 times at once", all.map((r) => r.code ?? r.status));
  const now = Math.floor(Date.now() / 1000);
  for (const [what, timestamp] of [["6 minutes old", now - 360], ["6 minutes ahead", now + 360]]) expect(`a request ${what}`, await demo.send(demo.signed("GET", "/v1/balance", undefined, null, { timestamp: String(timestamp) })), 401);
  for (const [what, timestamp] of [["not a number", "soon"], ["a fraction", `${now}.5`], ["a sign", `+${now}`], ["huge", "9".repeat(30)]]) expect(`timestamp: ${what}`, await demo.send(demo.signed("GET", "/v1/balance", undefined, null, { timestamp })), 400, 401);
  for (const [what, nonce] of [["empty", ""], ["10 KB", "n".repeat(10_000)], ["a colon and a star", "a:*"]]) { const r = await demo.send(demo.signed("GET", "/v1/balance", undefined, null, { nonce })); check(r.status < 500, `nonce: ${what}`, `${r.status} ${r.code}`); }
  const t = demo.signed("GET", "/v1/balance"); expect("query added after signing", await http("GET", "/v1/balance?x=1", { headers: t.headers }), 401);
}

console.log("── paths, as bytes on the wire");
const bytes = (method, path, headers = {}) => new Promise((done) => { const u = new URL(BASE_URL), r = raw({ host: u.hostname, port: u.port, method, path, headers }, (a) => { let t = ""; a.on("data", (d) => t += d).on("end", () => { let j = null; try { j = JSON.parse(t); } catch { /* */ } done({ status: a.statusCode, code: j?.code, text: t }); }); }); r.on("error", (e) => done({ status: 0, code: e.code, text: "" })); r.end(); });
const cookie = (s) => ({ Cookie: Object.entries(s.cookies).map(([k, v]) => `${k}=${v}`).join("; ") });
for (const path of ["/internal/signing-keys/" + DEMO_PK, "/internal/transactions/x", "/authorizations", "/inquiries", "/reversals", "/settlement-files", "/dashboard/payments", "/operator/ledger", "/actuator/env", "/actuator/health", "/v3/api-docs",
  "/api/internal/signing-keys/" + DEMO_PK, "/v1/internal/signing-keys/" + DEMO_PK, "/api/payments/../internal/signing-keys/" + DEMO_PK, "/api/payments/..%2f..%2finternal/signing-keys/" + DEMO_PK, "/api/payments/%2e%2e/operator/ledger",
  "/api/webhook-deliveries/..;/..;/internal/x", "/api/operator/ledger;x=1", "/api//operator/ledger", "/API/operator/ledger", "/api/operator/ledger/", "/api/webhook-endpoints/%5c..%5c", "/api/payments/%00", "/api/docs/../operator/ledger"]) {
  const r = await bytes("GET", path, cookie(shop));
  check((r.status >= 400 && r.status < 500) || (r.status === 200 && /<!doctype html>/i.test(r.text)), path.replace(DEMO_PK, "pk"), `${r.status} ${r.code ?? (r.text.startsWith("<") ? "the dashboard's page" : r.text.slice(0, 80))}`);
}
for (const path of ["/api/demo/network/../../authorizations", "/api/demo/shop/%2e%2e/orders", "/api/demo/network/authorizations/..%2f..%2f..%2finquiries"]) { const r = await bytes("GET", path, cookie(operator)); check(r.status >= 400 && r.status < 500, `operator: ${path}`, `${r.status} ${r.code}`); }

console.log("── the demo shop's controls, on its own public address, without a token");
for (const path of ["/demo/requests", "/%64emo/requests", "/%64%65%6D%6F/webhooks", "/v3/%61pi-docs"]) expect(path, await http("GET", SHOP_URL + path), 401);
for (const path of ["//demo/requests", "/%2564emo/requests", "/demo%2Frequests"]) expect(path, await http("GET", SHOP_URL + path), 400, 404);

console.log("── webhook addresses");
const urls = ["http://payment-service:31101/internal", "http://localhost:31150/actuator", "http://127.0.0.1/", "http://127.1/", "http://2130706433/", "http://0x7f000001/", "http://0177.0.0.1/", "http://[::1]/", "http://[::ffff:127.0.0.1]/", "http://[::ffff:a9fe:a9fe]/",
  "http://169.254.169.254/latest/meta-data", "http://0.0.0.0/", "http://10.0.0.1/", "http://192.168.1.1/", "http://host.docker.internal:31000/", "http://postgres:5432/", "http://localtest.me/", "http://10.0.0.1.nip.io/", "http://demo-shop@127.0.0.1/", "http://127.0.0.1#@demo-shop/", "http://demo-shop\\@127.0.0.1/",
  "http://demo-shop.:31140/webhooks", "http://demo-shop:31156/actuator/env", "ftp://demo-shop/", "file:///etc/passwd", "javascript:alert(1)", "http://", "http://exa mple.com/", "https://user:pw@example.com/hook"];
const accepted = [];
for (const url of urls) {
  const r = await second.call("POST", "/v1/webhook-endpoints", { url });
  const id = r.json?.id ?? r.json?.endpoint?.id;
  if (r.status === 201) accepted.push({ url, id });
  console.log(`     ${r.status} ${r.code ?? ""}  ${url}`);
}
if (accepted.length) {
  const id = await second.create();
  await second.call("POST", `/v1/payment-intents/${id}/cancel`);
  await sleep(9000);
  for (const a of accepted) {
    const tries = sql("webhooks", `SELECT d.status, a.status_code, a.error FROM deliveries d LEFT JOIN delivery_attempts a ON a.delivery_id = d.id WHERE d.endpoint_id = '${a.id}'`);
    check(tries.length > 0 && tries.every((t) => t.status_code === null), `registered, and nothing inside answered: ${a.url}`, tries);
    await second.call("DELETE", `/v1/webhook-endpoints/${a.id}`);
  }
}
finish();
