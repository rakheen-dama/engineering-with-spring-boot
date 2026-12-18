// Card requests that are malformed, oversized, interrupted or sent to the wrong place, each with a number of its own;
// then a search for those numbers in every log, database row, topic, Redis value and trace. Numbers are never printed.
import { constants, createPublicKey, publicEncrypt } from "node:crypto";
import { forms } from "../support/cards.ts";
import { JAEGER_URL } from "../support/env.ts";
import { Merchant, Staff, check, container, docker, encryptCard, finish, freshNumber, healthy, http, settled, sleep, sql, tally } from "./lib.mjs";

const m = new Merchant(), operator = await Staff.in("operator"), since = new Date().toISOString(), numbers = [];
const key = (await http("GET", "/v1/elements/key")).json;
const fresh = (how) => { const n = freshNumber(); numbers.push({ how, n }); return n; };
const encrypt = (content) => ({ version: 1, keyId: key.keyId, ciphertext: publicEncrypt({ key: createPublicKey({ key: { kty: key.jwk.kty, n: key.jwk.n, e: key.jwk.e }, format: "jwk" }), padding: constants.RSA_PKCS1_OAEP_PADDING, oaepHash: "sha256" }, Buffer.from(typeof content === "string" ? content : JSON.stringify(content))).toString("base64") });
const card = (number, more = {}) => ({ number, expMonth: 12, expYear: 2030, cvc: "123", issuedAt: key.now, ...more });
const json = (x) => JSON.stringify(x);
const bearer = { Authorization: `Bearer ${m.pk}`, "Content-Type": "application/json" };
const answers = {};
async function refused(how, call, statuses = [400, 413, 415, 422]) {
  const n = fresh(how), r = await call(n);
  answers[how] = r.status;
  check(statuses.includes(r.status) && !forms(n).some((f) => r.text.includes(f.text)), `${how}`, `${r.status} ${r.code}`);
}

// ── inside the envelope ──
await refused("wrong check digit", (n) => m.tokenize(encrypt(card(n.slice(0, -1) + ((Number(n.at(-1)) + 1) % 10)))));
await refused("a letter at the end", (n) => m.tokenize(encrypt(card(`${n}x`))));
await refused("a number as a JSON number", (n) => m.tokenize(encrypt(`{"number":${n},"expMonth":12,"expYear":2030,"cvc":"123","issuedAt":${key.now}}`)));
await refused("the number as the cvc", (n) => m.tokenize(encrypt(card(n, { cvc: n }))));
await refused("the number as a field name", (n) => m.tokenize(encrypt(card(n, { [n]: 1 }))));
await refused("broken JSON", (n) => m.tokenize(encrypt(`{"number":"${n}","expMonth":`)));
await refused("expired", (n) => m.tokenize(encrypt(card(n, { expYear: 2020 }))));
await refused("too old", (n) => m.tokenize(encrypt(card(n, { issuedAt: key.now - 3600_000 }))));
await refused("the number as the month", (n) => m.tokenize(encrypt(`{"number":"${n}","expMonth":${n},"expYear":2030,"cvc":"123","issuedAt":${key.now}}`)));
// ── outside it ──
await refused("plain on /v1/tokens", (n) => http("POST", "/v1/tokens", { headers: bearer, body: json({ card: card(n) }) }));
await refused("the number as the key id", (n) => m.tokenize({ ...encryptCard(n, key), keyId: n }));
await refused("the number as the ciphertext", (n) => m.tokenize({ version: 1, keyId: key.keyId, ciphertext: n }));
await refused("half a body", (n) => http("POST", "/v1/tokens", { headers: bearer, body: `{"encryptedCard":{"number":"${n}"` }));
await refused("a form", (n) => http("POST", "/v1/tokens", { headers: { ...bearer, "Content-Type": "application/x-www-form-urlencoded" }, body: `number=${n}` }));
await refused("100 KB on /v1/tokens", (n) => http("POST", "/v1/tokens", { headers: bearer, body: json({ card: card(n), pad: "x".repeat(100_000) }) }));
await refused("100 KB, chunked", (n) => fetch(`${process.env.BASE_URL ?? "http://localhost:31100"}/v1/tokens`, { method: "POST", duplex: "half", headers: bearer, body: new Blob([json({ card: card(n), pad: "x".repeat(100_000) })]).stream() }).then(async (r) => { const text = await r.text(); return { status: r.status, code: JSON.parse(text).code, text }; }));
const payment = await m.create();
await refused("a card in a signed charge", (n) => m.call("POST", `/v1/payment-intents/${payment}/transactions`, { card: card(n) }));
await refused("the number as the token", (n) => m.charge(payment, n));
await refused("the number as the currency", (n) => m.call("POST", "/v1/payment-intents", { amount: 100, currency: n }));
await refused("the number as the payment's id", (n) => m.get(n), [400, 404]);
// ── the failure paths, with good cards ──
const charge = async (how, around = async (f) => f()) => { const n = fresh(how), id = await m.create(1234, how), token = await m.token(n); answers[how] = (await around(() => m.charge(id, token))).json?.status; };
await operator.call("POST", "/api/demo/network/faults", { kind: "lose_answer" });
await charge("lost answer");
await operator.call("POST", "/api/demo/network/faults", { kind: "lose_request" });
await charge("lost request");
await charge("network down", async (f) => { await docker("stop", "-t", "1", container("card-network")); const r = await f(); await docker("start", container("card-network")); return r; });
await healthy();
await operator.call("POST", "/api/demo/network/faults", { kind: "slow_answer", delayMs: 3000 });
await charge("vault killed while asking", async (f) => { const r = f(); await sleep(1000); await docker("kill", container("card-vault")); const a = await r; await docker("start", container("card-vault")); return a; });
await healthy();
{ const n = fresh("never charged"); await m.token(n); }
console.log(`     the failure paths: ${json(Object.fromEntries(Object.entries(answers).filter(([, v]) => isNaN(v))))}`);
await settled();
await sleep(8000);                                             // spans and logs are written a moment later

// ── the search: every place must also give up something it is known to hold ──
const names = (await docker("ps", "-a", "--filter", "label=com.docker.compose.project=showcase-payment-system", "--format", "{{.Names}}")).trim().split("\n");
const places = {};
for (const n of names) places[`log of ${n.replace(/showcase-payment-system-|-1$/g, "")}`] = (await import("node:child_process")).spawnSync("sh", ["-c", `docker logs --since ${since} ${n} 2>&1`], { encoding: "utf8", maxBuffer: 1 << 29 }).stdout;
for (const db of ["payments", "vault", "reconciliation", "webhooks", "cardnetwork", "shop"]) places[`database ${db}`] = await docker("exec", container("postgres"), "pg_dump", "-U", "postgres", "--data-only", "--inserts", db);
for (const topic of ["payments.public.payment_intents", "payments.public.transactions", "connect_configs", "connect_offsets", "connect_statuses"])
  places[`topic ${topic}`] = await docker("exec", "-e", "KAFKA_HEAP_OPTS=-Xmx128m", container("kafka"), "sh", "-c", `/opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic ${topic} --from-beginning --timeout-ms 8000 --formatter-property print.key=true 2>/dev/null || true`);
places.redis = await docker("exec", container("redis"), "sh", "-c", "for k in $(redis-cli --scan); do echo \"$k\"; redis-cli --raw hgetall \"$k\" 2>/dev/null; redis-cli --raw get \"$k\" 2>/dev/null; done");
const from = since.replace(/\.\d+/, ""), to = new Date(Date.now() + 60_000).toISOString().replace(/\.\d+/, "");
for (const service of ["gateway", "card-vault", "payment-service", "card-network", "reconciliation-service", "webhook-service", "demo-shop"])
  places[`traces of ${service}`] = (await http("GET", `${JAEGER_URL}/api/v3/traces?query.service_name=${service}&query.start_time_min=${from}&query.start_time_max=${to}&query.num_traces=1500&query.search_depth=1500`, { timeout: 60_000 })).text;
for (const [place, text] of Object.entries(places)) {
  const found = numbers.filter(({ n }) => forms(n).some((f) => text.includes(f.text)) || text.includes(Buffer.from(n).toString("base64").slice(0, 20)));
  check(found.length === 0, `${numbers.length} numbers searched in ${place} (${Math.round(text.length / 1024)} KB)`, found.map((f) => f.how).join(", "));
}
check(places["database payments"].includes(payment) && places["topic payments.public.payment_intents"].includes(payment) && places["traces of payment-service"].includes("payment-intents"), "the same search finds the payment", "");
check(places["log of payment-service"].length > 100 && places["log of card-vault"].length > 100, "the logs aren't empty");
console.log(`     ${json(sql("vault", "SELECT count(*) AS cards, count(number_ciphertext) AS still_encrypted, count(*) FILTER (WHERE number_ciphertext IS NOT NULL AND used_at IS NOT NULL) AS used_and_encrypted FROM cards"))}`, tally([]));
finish();
