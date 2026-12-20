// Shared by the exploratory scripts: callers, SQL, docker, and the audit of every payment against the card network's
// own records. Run them from qa/ with the app up: node exploratory/<name>.mjs
// On k3d (QA_ENV=k3d) too, but for what only `docker` can do: see the function of that name.
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { encryptCard, freshNumber } from "../support/cards.ts";
import { BASE_URL, password, secret } from "../support/env.ts";
import { sign } from "../support/signing.ts";
import { APP, sql as rows } from "../support/stack.ts";

export { encryptCard, freshNumber, BASE_URL, secret, sign };
export const APPROVED = "4242424242424242";
export const DEMO_PK = "pk_test_demo00000000000000000000";
const run = promisify(execFile);
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
export const container = (name) => `showcase-payment-system-${name}-1`;
export const K3D = process.env.QA_ENV === "k3d";
/** Docker; on k3d only the five words that do something to a service, done to its Deployment. */
export async function docker(...args) {
  if (!K3D) return (await run("docker", args, { maxBuffer: 1 << 29 })).stdout;
  const [word, name] = [args[0], args.at(-1)], of = /^showcase-payment-system-(.+)-1$/.exec(name)?.[1];
  if (!of || !["stop", "kill", "start", "pause", "unpause"].includes(word)) throw new Error(`on k3d there is no: docker ${args.slice(0, 4).join(" ")}`);
  // In a process of its own: the helper waits for kubectl, and a load in this one would stand still meanwhile.
  const code = `import { service } from ${JSON.stringify(new URL("../support/infra.ts", import.meta.url).href)}; service(${JSON.stringify(APP)}, ${JSON.stringify(of === "redis" ? "valkey" : of)}).${word}();`;
  await run(process.execPath, ["--input-type=module", "-e", code]);
  return "";
}

/** Rows as objects, as the database's administrator. */
export function sql(database, query) {
  return JSON.parse(rows(database, `SELECT coalesce(json_agg(q), '[]') FROM (${query}) q`).map((r) => r.join("\t")).join("\n"));
}

/** One call. A connection that fails is an answer too: status 0. */
export async function http(method, url, { headers = {}, body, timeout = 30_000 } = {}) {
  const started = Date.now();
  try {
    const r = await fetch(url.startsWith("http") ? url : BASE_URL + url, { method, headers, body, redirect: "manual", signal: AbortSignal.timeout(timeout) });
    const text = await r.text();
    let json = null;
    try { json = JSON.parse(text); } catch { /* not JSON */ }
    return { status: r.status, code: json?.code ?? null, json, text, headers: r.headers, ms: Date.now() - started };
  } catch (e) {
    return { status: 0, code: e.cause?.code ?? e.name, json: null, text: "", headers: new Headers(), ms: Date.now() - started };
  }
}

/** A merchant's server. */
export class Merchant {
  constructor(pk = DEMO_PK, sk = secret("SHOP_SECRET_KEY")) { this.pk = pk; this.sk = sk; }
  signed(method, target, body, idempotencyKey, extra = {}) {
    return sign(this.pk, this.sk, { method, target, body: body === undefined ? "" : typeof body === "string" ? body : JSON.stringify(body), idempotencyKey: idempotencyKey ?? null, ...extra });
  }
  send(r, timeout) { return http(r.method, r.target, { headers: r.headers, body: r.body || undefined, timeout }); }
  call(method, target, body, key, timeout) { return this.send(this.signed(method, target, body, key), timeout); }
  async create(amount = 1000, description = "exploratory", currency = "usd", key) {
    const r = await this.call("POST", "/v1/payment-intents", { amount, currency, description }, key);
    if (r.status !== 201) throw new Error(`create: ${r.status} ${r.code}`);
    return r.json.id;
  }
  async tokenize(encryptedCard) {
    return http("POST", "/v1/tokens", { headers: { Authorization: `Bearer ${this.pk}`, "Content-Type": "application/json" }, body: JSON.stringify({ encryptedCard }) });
  }
  async token(number = APPROVED) {
    const key = (await http("GET", "/v1/elements/key")).json;
    const r = await this.tokenize(encryptCard(number, key));
    if (r.status !== 201) throw new Error(`token: ${r.status} ${r.code}`);
    return r.json.id;
  }
  charge(payment, token, key, timeout) { return this.call("POST", `/v1/payment-intents/${payment}/transactions`, { paymentMethod: token }, key, timeout); }
  get(payment) { return this.call("GET", `/v1/payment-intents/${payment}`); }
}

/** A dashboard user. */
export class Staff {
  cookies = {};
  constructor(user) { this.user = user; }
  static async in(user) { const s = new Staff(user); await s.signIn(); return s; }
  async signIn() {
    await this.call("GET", "/api/session");
    const r = await this.call("POST", "/api/session", { username: this.user, password: password(this.user) });
    if (r.status !== 200) throw new Error(`sign-in ${this.user}: ${r.status} ${r.code}`);
    await this.call("GET", "/api/session");
  }
  async call(method, path, body, extra = {}, timeout) {
    const headers = { Cookie: Object.entries(this.cookies).map(([k, v]) => `${k}=${v}`).join("; "), ...extra };
    if (method !== "GET") headers["X-XSRF-TOKEN"] ??= decodeURIComponent(this.cookies["XSRF-TOKEN"] ?? "");
    if (body !== undefined) headers["Content-Type"] ??= "application/json";
    const r = await http(method, path, { headers, body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body), timeout });
    for (const c of r.headers.getSetCookie?.() ?? []) {
      const [, name, value] = /^([^=]+)=([^;]*)/.exec(c);
      if (value) this.cookies[name] = value; else delete this.cookies[name];
    }
    return r;
  }
}

let failed = 0;
export function check(ok, what, detail = "") {
  if (!ok) failed++;
  console.log(`${ok ? "ok  " : "FAIL"} ${what}${detail === "" ? "" : `: ${typeof detail === "string" ? detail : JSON.stringify(detail)}`}`);
  return ok;
}
export const finish = () => { console.log(failed ? `\n${failed} check(s) failed` : "\nall checks passed"); process.exit(failed ? 1 : 0); };
export const tally = (list) => Object.entries(list.reduce((t, k) => ({ ...t, [k]: (t[k] ?? 0) + 1 }), {})).map(([k, n]) => `${n}× ${k}`).join(", ");

export async function until(what, seconds, fn, every = 500) {
  const started = Date.now();
  for (;;) {
    let v;
    try { v = await fn(); } catch { /* not yet */ }
    if (v) return { v, took: (Date.now() - started) / 1000 };
    if (Date.now() - started > seconds * 1000) { check(false, `within ${seconds} s: ${what}`); return { v: null, took: null }; }
    await sleep(every);
  }
}
export const healthy = () => until("every service UP", 120, async () => (await http("GET", "/api/system/health", { timeout: 5000 })).json?.status === "UP");
export const settled = (seconds = 150) => until("no payment open, and the books know every charge", seconds, () =>
  sql("payments", "SELECT count(*) n FROM transactions WHERE status IN ('pending','unknown')")[0].n === 0
  && sql("payments", "SELECT count(*) n FROM transactions WHERE status = 'succeeded'")[0].n === sql("reconciliation", "SELECT count(*) n FROM journals WHERE kind = 'charge'")[0].n
  && sql("webhooks", "SELECT count(*) n FROM deliveries WHERE status = 'pending'")[0].n === 0, 1000);

/** Every payment there is: what the network charged, what we say, what the books, the history and the webhooks say. */
export function audit(title = "audit") {
  const network = new Map(sql("cardnetwork", "SELECT reference, order_id, status, amount, currency FROM authorizations").map((a) => [a.reference, a]));
  const intents = new Map(sql("payments", "SELECT id, merchant_id, status, amount, currency FROM payment_intents").map((i) => [i.id, i]));
  const transactions = sql("payments", "SELECT id, payment_intent_id, merchant_id, status, amount, currency, resolved_by FROM transactions");
  const entries = sql("reconciliation", "SELECT j.kind, j.reference, j.merchant_id, e.account, e.currency, e.amount FROM journals j JOIN entries e ON e.journal_id = j.id");
  const history = sql("reconciliation", "SELECT DISTINCT ON (entity, entity_id) entity_id, status FROM history ORDER BY entity, entity_id, lsn DESC");
  const differently = new Set(sql("reconciliation", "SELECT reference FROM discrepancies WHERE kind = 'settled_differently'").map((d) => d.reference));
  const events = sql("webhooks", "SELECT payment_intent, type, count(*) n FROM events GROUP BY 1, 2");
  const approvals = {};
  for (const a of network.values()) if (a.status === "approved") (approvals[a.order_id] ??= []).push(a.reference);
  const bad = { twice: [], paidNotRecorded: [], recordedNotPaid: [], intentOff: [], journalOff: [], unbalanced: [], historyOff: [], eventsOff: [] };
  for (const [order, refs] of Object.entries(approvals)) if (refs.length > 1) bad.twice.push({ order, refs });
  const byIntent = {};
  const known = new Set(transactions.map((t) => t.id));
  for (const a of network.values()) if (a.status === "approved" && !known.has(a.reference)) bad.paidNotRecorded.push(a.reference);
  const charged = new Map(entries.filter((e) => e.kind === "charge" && e.account === "network_receivable").map((e) => [e.reference, e]));
  const latest = new Map(history.map((h) => [h.entity_id, h.status]));
  for (const t of transactions) {
    (byIntent[t.payment_intent_id] ??= []).push(t);
    const theirs = network.get(t.id);
    if (theirs?.status === "approved" && t.status !== "succeeded") bad.paidNotRecorded.push(`${t.id} ${t.status}`);
    if (t.status === "succeeded" && (theirs?.status !== "approved" || theirs.amount !== t.amount || theirs.currency !== t.currency) && !differently.has(t.id)) bad.recordedNotPaid.push(`${t.id} ${theirs?.status}`);
    const j = charged.get(t.id);
    if ((t.status === "succeeded") !== Boolean(j) || (j && (j.amount !== t.amount || j.currency !== t.currency || j.merchant_id !== t.merchant_id))) bad.journalOff.push(`${t.id} ${t.status}`);
    if (latest.get(t.id) !== t.status) bad.historyOff.push(`${t.id} ${t.status} / ${latest.get(t.id)}`);
  }
  for (const i of intents.values()) {
    const ts = byIntent[i.id] ?? [];
    const open = ts.filter((t) => t.status === "pending" || t.status === "unknown").length, paid = ts.filter((t) => t.status === "succeeded").length;
    const expected = paid ? "succeeded" : open ? "processing" : null;
    if (paid + open > 1 || (expected ? i.status !== expected : !["requires_payment_method", "canceled"].includes(i.status))) bad.intentOff.push(`${i.id} ${i.status} paid ${paid} open ${open}`);
    if (latest.get(i.id) !== i.status) bad.historyOff.push(`${i.id} ${i.status} / ${latest.get(i.id)}`);
    const told = events.find((e) => e.payment_intent === i.id && e.type === "payment_intent.succeeded")?.n ?? 0;
    if (told !== (paid ? 1 : 0)) bad.eventsOff.push(`${i.id} paid ${paid}, told ${told}`);
  }
  const sums = {};
  for (const e of entries) { sums[e.currency] = (sums[e.currency] ?? 0) + e.amount; sums[`${e.kind} ${e.reference}`] = (sums[`${e.kind} ${e.reference}`] ?? 0) + e.amount; }
  bad.unbalanced = Object.entries(sums).filter(([, s]) => s !== 0);
  const unusable = sql("reconciliation", "SELECT count(*) n FROM unusable_records")[0].n;
  const failedDeliveries = sql("webhooks", "SELECT count(*) n FROM deliveries WHERE status = 'failed' AND endpoint_id IN (SELECT id FROM endpoints WHERE deleted_at IS NULL)")[0].n;
  const numbersKept = sql("vault", "SELECT count(*) n FROM cards WHERE number_ciphertext IS NOT NULL AND (used_at IS NOT NULL OR created_at < now() - interval '17 minutes')")[0].n;
  console.log(`\n== ${title}: ${intents.size} payments, ${transactions.length} attempts (${tally(transactions.map((t) => `${t.status} by ${t.resolved_by}`))}), ${[...network.values()].filter((a) => a.status === "approved").length} approvals`);
  for (const [what, list] of Object.entries(bad)) check(list.length === 0, what, list.length ? `${list.length}: ${JSON.stringify(list.slice(0, 5))}` : "none");
  check(unusable === 0, "unusable records", String(unusable));
  check(failedDeliveries === 0, "failed deliveries", String(failedDeliveries));
  check(numbersKept === 0, "card numbers still encrypted in the vault after use", String(numbersKept));
}
