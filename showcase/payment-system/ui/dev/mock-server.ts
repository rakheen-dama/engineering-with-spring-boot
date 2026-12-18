// Canned answers for building the UI without the app. Development only: nothing in src/ imports this, so it is never in
// the bundle. It keeps the contract's shapes (src/app/types.ts), roles, sessions, CSRF rule and error codes, in memory.
//
//   npm run dev:mock        the dev server on 31190, with these answers behind it
//   node dev/mock-server.ts [port]     also serves dist/, as the gateway does (qa/screens uses it)
//
// Sign in as demo, other or operator with the password "demo". To see an error or an ended session:
//   POST /__mock/fail   {"path": "/api/balance", "status": 502, "code": "upstream-unavailable", "service": "..."}  (null status: stop)
//   POST /__mock/pay    {"id": "pi_...", "outcome": "succeeded" | "declined" | "lost"}     as if a customer paid
//   POST /__mock/end-sessions, /__mock/stream {"state": "down"}, /__mock/reset
import { randomBytes } from "node:crypto";
import { createReadStream, existsSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import path from "node:path";
import type {
  Attempt, Change, ChangeStream, Delivery, DeliveryDetails, Discrepancy, Fact, FaultKind, History, Inquiry, Journal, NetworkRecord, Payment,
  PaymentRow, Session, SettlementRun, ShopRequest, ShopWebhook, WebhookEndpoint,
} from "../src/app/types.ts";

const port = Number(process.argv[2] ?? 31191);
const dist = path.resolve(import.meta.dirname, "../dist");
const id = (prefix: string) => prefix + randomBytes(24).toString("hex").slice(0, 24);
const ago = (seconds: number) => new Date(Date.now() - seconds * 1000).toISOString();
const now = () => ago(0);

type Owned = Payment & { merchantId: string };
interface State {
  sessions: Map<string, Session>;
  payments: Owned[];
  changes: Map<string, Change[]>;
  deliveries: (DeliveryDetails & { merchantId: string })[];
  endpoints: (WebhookEndpoint & { merchantId: string })[];
  inquiries: Inquiry[];
  runs: SettlementRun[];
  discrepancies: Discrepancy[];
  journals: Journal[];
  network: NetworkRecord[];
  faults: { kind: FaultKind; delayMs: number | null }[];
  holding: number;
  shopMode: "normal" | "unavailable";
  shopRequests: ShopRequest[];
  shopWebhooks: ShopWebhook[];
  stream: ChangeStream["state"];
  failures: Map<string, { status: number; code: string; service?: string }>;
  lsn: number;
}
let s: State;

const fact = (key: string, text: string): Fact => ({ key, text });

function record(p: Owned, entity: Change["entity"], entityId: string, op: Change["op"], status: string, at = now()) {
  if (s.stream === "down") return;
  const list = s.changes.get(p.id) ?? [];
  list.push({ entity, entityId, op, status, lsn: String((s.lsn += 168)), committedAt: at, recordedAt: new Date(Date.parse(at) + 180).toISOString() });
  s.changes.set(p.id, list);
}

function create(merchantId: string, amount: number, currency: string, description: string | null, at = now()): Owned {
  const p: Owned = { id: id("pi_"), object: "payment_intent", merchantId, amount, currency, description, status: "requires_payment_method", lastError: null, createdAt: at, updatedAt: at, transactions: [] };
  s.payments.unshift(p);
  record(p, "payment_intent", p.id, "c", p.status, at);
  return p;
}

function notify(p: Owned, type: Delivery["type"], at = now()) {
  for (const e of s.endpoints.filter((e) => e.merchantId === p.merchantId)) {
    const ok = s.shopMode === "normal";
    const eventId = id("evt_");
    s.deliveries.unshift({
      id: String(s.deliveries.length + 1), merchantId: p.merchantId, eventId, type, paymentIntent: p.id, endpointId: e.id, url: e.url, status: ok ? "delivered" : "pending",
      attempts: ok ? 1 : 3, maxAttempts: 12, nextAttemptAt: ok ? null : ago(-18), lastError: ok ? null : "503", createdAt: at, deliveredAt: ok ? at : null,
      facts: ok ? [] : [fact("delivery-retry", "attempt 3 of 12 failed: 503; next in 18 s")],
      payload: JSON.stringify({ id: eventId, type, created: Math.floor(Date.parse(at) / 1000), data: { object: { id: p.id, object: "payment_intent", amount: p.amount, currency: p.currency, status: p.status, lastError: p.lastError } } }),
      attemptLog: ok ? [{ number: 1, at, durationMs: 14, statusCode: 200, error: null }] : [1, 2, 3].map((n) => ({ number: n, at, durationMs: 9, statusCode: 503, error: null })),
    });
    s.shopWebhooks.push({ at, eventId, type, paymentIntent: p.id, verified: true, repeat: false, answered: ok ? 200 : 503 });
  }
}

function book(p: Owned, t: Attempt, at = now()) {
  const journal: Journal = {
    id: 801 + s.journals.length, kind: "charge", reference: t.id, merchantId: p.merchantId, currency: p.currency, postedAt: at,
    entries: [{ account: "network_receivable", amount: p.amount }, { account: "merchant_payable", amount: -p.amount }],
  };
  s.journals.unshift(journal);
}

const set = (p: Owned, status: Payment["status"], at = now()) => {
  p.status = status;
  p.updatedAt = at;
  record(p, "payment_intent", p.id, "u", status, at);
};
const setAttempt = (p: Owned, t: Attempt, status: Attempt["status"], by: Attempt["resolvedBy"], at = now()) => {
  t.status = status;
  t.resolvedBy = by;
  t.updatedAt = at;
  record(p, "transaction", t.id, "u", status, at);
};

function pay(p: Owned, outcome: "succeeded" | "declined" | "lost", last4 = outcome === "declined" ? "0002" : "4242", at = now()) {
  const card = { brand: "visa", last4 };
  const t: Attempt = { id: id("tx_"), object: "transaction", paymentIntent: p.id, amount: p.amount, currency: p.currency, status: "pending", card, declineCode: null, resolvedBy: null, createdAt: at, updatedAt: at, facts: [] };
  set(p, "processing", at);
  p.transactions.push(t);
  record(p, "transaction", t.id, "c", "pending", at);
  notify(p, "payment_intent.processing", at);
  const net: NetworkRecord = { reference: t.id, order: p.id, merchant: p.merchantId, last4, amount: p.amount, currency: p.currency, status: outcome === "declined" ? "declined" : "approved", authCode: outcome === "declined" ? null : "A1B2C3", declineCode: outcome === "declined" ? "card_declined" : null, at, settlement: { included: true, amount: null } };
  s.network.unshift(net);
  if (outcome === "lost") {
    setAttempt(p, t, "unknown", null, at);
    t.facts = [fact("no-answer", "no answer after 8 s: the network may or may not have charged")];
    s.inquiries.unshift({ reference: t.id, paymentIntent: p.id, merchantId: p.merchantId, amount: p.amount, currency: p.currency, state: "open", attempts: 1, maxAttempts: 8, nextAt: ago(-10), result: null, openedAt: at });
    return;
  }
  t.facts = [fact("recorded-first", "attempt recorded before the network was asked; no database connection held for 212 ms"), fact("card-erased", "card number erased from the vault 3 ms after the answer")];
  if (outcome === "succeeded") {
    setAttempt(p, t, "succeeded", "network", at);
    set(p, "succeeded", at);
    notify(p, "payment_intent.succeeded", at);
    book(p, t, at);
  } else {
    t.declineCode = "card_declined";
    setAttempt(p, t, "failed", "network", at);
    p.lastError = "card_declined";
    set(p, "requires_payment_method", at);
    notify(p, "payment_intent.payment_failed", at);
  }
}

/** The inquiry's answer, some seconds later: what live refresh is for. */
function settleLost(p: Owned) {
  const t = p.transactions.find((t) => t.status === "unknown");
  if (!t) return;
  setAttempt(p, t, "succeeded", "inquiry");
  set(p, "succeeded");
  notify(p, "payment_intent.succeeded");
  book(p, t);
  const inquiry = s.inquiries.find((i) => i.reference === t.id);
  if (inquiry) Object.assign(inquiry, { state: "resolved", attempts: 2, nextAt: null, result: "approved" });
}

function reset() {
  s = {
    sessions: new Map(), payments: [], changes: new Map(), deliveries: [], inquiries: [], runs: [], discrepancies: [], journals: [], network: [], faults: [], holding: 0,
    shopMode: "normal", shopRequests: [], shopWebhooks: [], stream: "streaming", failures: new Map(), lsn: 52_758_000,
    endpoints: [{ id: id("we_"), object: "webhook_endpoint", url: "http://demo-shop:31140/webhooks", createdAt: ago(90_000), merchantId: "m_demo" }],
  };
  create("m_other", 4900, "gbp", "Print no. 7", ago(80_000));
  pay(s.payments[0], "succeeded", "1881", ago(79_990));
  for (let i = 0; i < 28; i++) {
    const at = ago(70_000 - i * 2000);
    const p = create("m_demo", 1250 + i * 37, (["usd", "usd", "eur", "gbp"] as const)[i % 4], i % 3 ? `Order ${1000 + i}` : null, at);
    if (i % 9 !== 4) pay(p, i % 7 === 3 ? "declined" : "succeeded", undefined, at);
  }
  const bad = s.network.filter((n) => n.status === "approved" && n.merchant === "m_demo").slice(0, 2);
  bad.forEach((n, i) =>
    s.discrepancies.push({
      id: String(i + 1), reference: n.reference, paymentIntent: n.order, merchantId: n.merchant, kind: i ? "amount_mismatch" : "missing_at_network",
      ours: { status: "succeeded", amount: n.amount!, currency: n.currency! }, theirs: i ? { status: "approved", amount: n.amount! - 50, currency: n.currency! } : null,
      state: "open", firstSeenAt: ago(3000), lastSeenAt: ago(600), closedAt: null, closedBecause: null, review: null,
    }));
  s.runs.push({ id: "1", date: ago(86_400).slice(0, 10), state: "done", startedBy: "schedule", startedAt: ago(3000), finishedAt: ago(2998), cutoff: ago(3030), lines: 31, matched: 29, resolved: 0, discrepancies: 2, error: null });
  s.runs.push({ id: "0", date: ago(172_800).slice(0, 10), state: "failed", startedBy: "schedule", startedAt: ago(89_000), finishedAt: ago(88_998), cutoff: null, lines: null, matched: null, resolved: null, discrepancies: null, error: "card-network-unavailable" });
  s.shopRequests.push({ at: ago(20), method: "POST", path: `/orders/${id("ord_")}/pay`, headers: { "content-type": "application/json", host: "127.0.0.1:31140" }, body: JSON.stringify({ token: id("tok_"), idempotencyKey: "0b1f7a52-43f5-4f35-9d24-5e6f3f1c2a10" }) });
  s.shopRequests.push({ at: ago(30), method: "GET", path: "/", headers: { host: "127.0.0.1:31140" }, body: "" });
}
reset();

const USERS: Record<string, Session> = {
  demo: { username: "demo", role: "merchant", merchant: { id: "m_demo", name: "Demo Mugs" } },
  other: { username: "other", role: "merchant", merchant: { id: "m_other", name: "Other Prints" } },
  operator: { username: "operator", role: "operator", merchant: null },
};

class Refused extends Error {
  readonly status: number;
  readonly code: string;
  readonly more: object;
  constructor(status: number, code: string, detail: string, more: object = {}) {
    super(detail);
    this.status = status;
    this.code = code;
    this.more = more;
  }
}

function page<T>(all: T[], query: URLSearchParams) {
  const limit = Number(query.get("limit") ?? 25);
  const from = query.get("cursor") ? Number(Buffer.from(query.get("cursor")!, "base64url").toString()) : 0;
  if (!Number.isInteger(from)) throw new Refused(400, "invalid-request", "The request is wrong.", { errors: [{ field: "cursor", message: "is not one we gave out" }] });
  return { items: all.slice(from, from + limit), nextCursor: from + limit < all.length ? Buffer.from(String(from + limit)).toString("base64url") : null };
}
const unowned = <T extends { merchantId: string | null }>({ merchantId: _, ...rest }: T) => rest;
const found = <T,>(thing: T | undefined): T => {
  if (!thing) throw new Refused(404, "not-found", "There is no such thing.");
  return thing;
};
const sums = (entries: { currency: string; amount: number }[]) => {
  const by = new Map<string, number>();
  for (const e of entries) by.set(e.currency, (by.get(e.currency) ?? 0) + e.amount);
  return [...by].sort(([a], [b]) => a.localeCompare(b)).map(([currency, amount]) => ({ currency, amount }));
};
const legs = () => s.journals.flatMap((j) => j.entries.map((e) => ({ ...e, currency: j.currency, reference: j.reference, merchantId: j.merchantId, at: j.postedAt })));

function merchantApi(method: string, parts: string[], query: URLSearchParams, body: any, me: string): unknown {
  const [what, one, more] = parts;
  if (what === "payments") {
    const mine = s.payments.filter((p) => p.merchantId === me);
    if (!one) {
      const wanted = mine.filter((p) => !query.get("status") || p.status === query.get("status"));
      return page(wanted.map((p): PaymentRow => {
        const { id, amount, currency, description, status, lastError, createdAt, updatedAt } = p;
        return { id, amount, currency, description, status, lastError, card: p.transactions.at(-1)?.card ?? null, attempts: p.transactions.length, createdAt, updatedAt };
      }), query);
    }
    const p = found(mine.find((p) => p.id === one));
    if (!more) return unowned(p);
    if (more === "cancel" && method === "POST") {
      if (p.status === "processing" || p.status === "succeeded") throw new Refused(409, "payment-not-cancelable", `The payment is ${p.status}.`, { paymentStatus: p.status });
      if (p.status !== "canceled") set(p, "canceled");
      return unowned(p);
    }
    if (more === "history") {
      const items = s.changes.get(p.id) ?? [];
      const journals = s.journals.filter((j) => p.transactions.some((t) => t.id === j.reference));
      return { items, facts: [...(items.length ? [fact("history-lag", "history arrived 180 ms after the commit")] : []), ...journals.map((j) => fact("journal-posted", `journal ${j.id}: +${(p.amount / 100).toFixed(2)} network receivable, −${(p.amount / 100).toFixed(2)} merchant payable, sum 0`))] } satisfies History;
    }
    if (more === "webhooks") return { items: s.deliveries.filter((d) => d.paymentIntent === p.id).map(({ payload: _p, attemptLog: _a, ...d }) => unowned(d)).reverse() };
  }
  if (what === "balance") return { object: "balance", available: sums(legs().filter((l) => l.account === "merchant_payable" && l.merchantId === me).map((l) => ({ currency: l.currency, amount: -l.amount }))) };
  if (what === "developers") return { merchantId: me, name: me === "m_demo" ? "Demo Mugs" : "Other Prints", publishableKey: me === "m_demo" ? "pk_test_demo00000000000000000000" : "pk_test_other0000000000000000000" };
  if (what === "webhook-endpoints") {
    const mine = s.endpoints.filter((e) => e.merchantId === me);
    if (method === "GET") return { items: mine.map(unowned) };
    if (method === "DELETE") {
      const e = found(mine.find((e) => e.id === one));
      s.endpoints = s.endpoints.filter((x) => x !== e);
      return undefined;
    }
    const known = mine.find((e) => e.url === body.url);
    if (known) throw new Refused(409, "webhook-endpoint-exists", "This address is registered already. Delete it first to get a new secret.", { endpointId: known.id });
    if (/localhost|127\.|10\.|192\.168/.test(body.url)) throw new Refused(422, "webhook-url-refused", "The address must be a public http(s) address.");
    const e = { id: id("we_"), object: "webhook_endpoint" as const, url: body.url, createdAt: now(), merchantId: me };
    s.endpoints.unshift(e);
    return { ...unowned(e), secret: `whsec_${randomBytes(24).toString("hex")}` };
  }
  if (what === "webhook-deliveries") {
    const mine = s.deliveries.filter((d) => d.merchantId === me);
    if (one) return unowned(found(mine.find((d) => d.id === one)));
    return page(mine.filter((d) => (!query.get("status") || d.status === query.get("status")) && (!query.get("endpointId") || d.endpointId === query.get("endpointId"))).map(({ payload: _p, attemptLog: _a, ...d }) => unowned(d)), query);
  }
  return found(undefined);
}

function operatorApi(method: string, parts: string[], query: URLSearchParams, body: any, me: string): unknown {
  const [what, one, more] = parts;
  const state = query.get("state") ?? "open";
  if (what === "inquiries") return page(s.inquiries.filter((i) => state === "all" || i.state === state), query);
  if (what === "discrepancies" && !one) return page(s.discrepancies.filter((d) => state === "all" || d.state === state), query);
  if (what === "discrepancies" && more === "review") {
    const d = found(s.discrepancies.find((d) => d.id === one));
    if (d.review) throw new Refused(409, "discrepancy-reviewed", "It has been reviewed already.");
    if (d.state === "closed") throw new Refused(409, "discrepancy-closed", "It has closed.");
    d.review = { note: body.note, by: me, at: now() };
    return d;
  }
  if (what === "settlement-runs") {
    if (method === "GET") return page(s.runs, query);
    const date = body?.date ?? now().slice(0, 10);
    const running = s.runs.find((r) => r.state === "running" && r.date === date);
    if (running) throw new Refused(409, "settlement-running", "That date is being run.", { runId: running.id });
    const run: SettlementRun = { id: String(s.runs.length + 1), date, state: "running", startedBy: me, startedAt: now(), finishedAt: null, cutoff: null, lines: null, matched: null, resolved: null, discrepancies: null, error: null };
    s.runs.unshift(run);
    setTimeout(() => Object.assign(run, { state: "done", finishedAt: now(), cutoff: run.startedAt, lines: s.network.length, matched: s.network.length - 2, resolved: 0, discrepancies: 2 }), 1500).unref();
    return run;
  }
  if (what === "ledger" && !one) {
    const accounts = (["network_receivable", "merchant_payable"] as const).flatMap((account) => sums(legs().filter((l) => l.account === account)).map((m) => ({ account, ...m })));
    return { accounts, totals: sums(accounts), journals: s.journals.length };
  }
  if (what === "ledger" && one === "open-items") {
    return page(s.journals.map((j) => ({ reference: j.reference, paymentIntent: s.network.find((n) => n.reference === j.reference)?.order ?? null, merchantId: j.merchantId, currency: j.currency, amount: j.entries[0].amount, since: j.postedAt })).reverse(), query);
  }
  if (what === "ledger" && one === "journals") return page(s.journals.filter((j) => !query.get("reference") || j.reference === query.get("reference")), query);
  return found(undefined);
}

function demoApi(method: string, parts: string[], query: URLSearchParams, body: any): unknown {
  const [who, what, one] = parts;
  if (who === "network" && what === "authorizations") {
    if (method === "PUT") {
      const n = found(s.network.find((n) => n.reference === one));
      if (n.status !== "approved") throw new Refused(409, "authorization-not-settling", "Only an approval settles.");
      n.settlement = body;
      return n;
    }
    const items = query.get("order") ? s.network.filter((n) => n.order === query.get("order")) : s.network.slice(0, 50);
    return { approvals: items.filter((n) => n.status === "approved").length, items };
  }
  if (who === "network" && what === "faults") {
    if (method === "POST") {
      if (body.kind === "slow_answer" && !(body.delayMs >= 1 && body.delayMs <= 7000)) throw new Refused(400, "invalid-request", "The request is wrong.", { errors: [{ field: "delayMs", message: "must be 1 to 7000" }] });
      for (let i = 0; i < (body.count ?? 1); i++) s.faults.push({ kind: body.kind, delayMs: body.delayMs ?? null });
    }
    if (method === "DELETE") s.faults = [];
    return { waiting: s.faults, holding: s.holding };
  }
  if (who === "shop" && what === "webhook-mode") {
    if (method === "PUT") s.shopMode = body.mode;
    return { mode: s.shopMode, endpointId: s.endpoints.find((e) => e.url.includes("demo-shop"))?.id ?? null };
  }
  if (who === "shop" && what === "requests") return { items: s.shopRequests.slice(0, Number(query.get("limit") ?? 100)) };
  if (who === "shop" && what === "webhooks") return { items: s.shopWebhooks.filter((w) => !query.get("paymentIntent") || w.paymentIntent === query.get("paymentIntent")) };
  return found(undefined);
}

function control(what: string, body: any): unknown {
  if (what === "reset") reset();
  else if (what === "end-sessions") s.sessions.clear();
  else if (what === "stream") s.stream = body.state;
  else if (what === "fail") body.status ? s.failures.set(body.path, body) : s.failures.delete(body.path);
  else if (what === "create") return unowned(create("m_demo", body.amount ?? 2499, body.currency ?? "usd", body.description ?? "Mug"));
  else if (what === "settle") settleLost(found(s.payments.find((p) => p.id === body.id)));
  else if (what === "pay") {
    const p = found(s.payments.find((p) => p.id === body.id));
    pay(p, body.outcome);
  } else throw new Refused(404, "not-found", "No such control.");
  return {};
}

const cookies = (request: IncomingMessage) => Object.fromEntries((request.headers.cookie ?? "").split("; ").map((c) => c.split("=", 2)));

async function answer(request: IncomingMessage, response: ServerResponse): Promise<unknown> {
  const at = new URL(request.url ?? "/", "http://mock");
  const method = request.method ?? "GET";
  let text = "";
  for await (const chunk of request) text += chunk;
  const body = text ? JSON.parse(text) : undefined;
  if (at.pathname.startsWith("/__mock/")) return control(at.pathname.slice("/__mock/".length), body);

  const jar = cookies(request);
  const [, , ...parts] = at.pathname.split("/").map(decodeURIComponent);
  const name = parts.join("/");
  if (name === "session" || !jar["XSRF-TOKEN"]) response.appendHeader("Set-Cookie", `XSRF-TOKEN=${jar["XSRF-TOKEN"] ?? randomBytes(16).toString("hex")}; Path=/; SameSite=Strict`);
  if (method !== "GET" && (!jar["XSRF-TOKEN"] || request.headers["x-xsrf-token"] !== jar["XSRF-TOKEN"])) throw new Refused(403, "csrf", "The X-XSRF-TOKEN header is missing or wrong.");
  const failure = s.failures.get(at.pathname) ?? [...s.failures].find(([p]) => p.endsWith("*") && at.pathname.startsWith(p.slice(0, -1)))?.[1];
  if (failure) throw new Refused(failure.status, failure.code, `${failure.service ?? "the service"} unavailable`, failure.service ? { service: failure.service } : {});

  if (name === "meta") return { app: "payment-system", name: "Copperbell", environment: "mock", jaegerUrl: "http://localhost:31130", lessonUrl: "https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/system-designs/payment-system", apiDocs: "/swagger-ui.html", demo: true, demoShopUrl: "http://127.0.0.1:31140", currencies: ["usd", "eur", "gbp"] };
  if (name === "system/health") {
    const down = [...s.failures.values()].flatMap((f) => (f.service ? [f.service] : []));
    const services = Object.fromEntries(["gateway", "payment-service", "card-vault", "reconciliation-service", "webhook-service", "card-network", "demo-shop"].map((n) => [n, down.includes(n) ? "DOWN" : "UP"]));
    return { status: down.length ? "DEGRADED" : "UP", services };
  }
  if (name === "session" && method === "POST") {
    const user = USERS[body.username];
    if (!user || body.password !== "demo") throw new Refused(401, "bad-credentials", "The user name or the password is wrong.");
    const key = randomBytes(16).toString("hex");
    s.sessions.set(key, user);
    response.appendHeader("Set-Cookie", `COPPERBELL_SESSION=${key}; Path=/; HttpOnly; SameSite=Strict`);
    // A new session, a new token, as Spring Security does it.
    response.appendHeader("Set-Cookie", `XSRF-TOKEN=${randomBytes(16).toString("hex")}; Path=/; SameSite=Strict`);
    return user;
  }
  const me = s.sessions.get(jar["COPPERBELL_SESSION"] ?? "");
  if (!me) throw new Refused(401, "not-signed-in", "Sign in first.");
  if (name === "session") {
    if (method === "GET") return me;
    s.sessions.delete(jar["COPPERBELL_SESSION"]);
    return undefined;
  }
  if (name === "change-stream") {
    return s.stream === "down"
      ? { state: "down", waitingBytes: 1_258_291, checkedAt: now(), facts: [fact("stream-behind", "change stream behind: connector down, 1.2 MB waiting")] }
      : { state: s.stream, waitingBytes: 0, checkedAt: now(), facts: [fact("stream-streaming", "change stream running: 0 bytes waiting")] };
  }
  const operators = parts[0] === "operator" || parts[0] === "demo";
  if (operators !== (me.role === "operator")) throw new Refused(403, "wrong-role", "Your account can't do this.");
  if (parts[0] === "operator") return operatorApi(method, parts.slice(1), at.searchParams, body, me.username);
  if (parts[0] === "demo") return demoApi(method, parts.slice(1), at.searchParams, body);
  return merchantApi(method, parts, at.searchParams, body, me.merchant!.id);
}

const created = (method: string, pathname: string) => (method !== "POST" ? 200 : pathname === "/api/webhook-endpoints" ? 201 : pathname === "/api/operator/settlement-runs" ? 202 : 200);
const TYPES: Record<string, string> = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };

const server = createServer(async (request, response) => {
  const pathname = new URL(request.url ?? "/", "http://mock").pathname;
  if (!pathname.startsWith("/api/") && !pathname.startsWith("/__mock/")) {
    const file = path.join(dist, pathname === "/" ? "index.html" : pathname);
    if (!file.startsWith(dist + path.sep) || !existsSync(file)) return void response.writeHead(404).end();
    response.writeHead(200, { "Content-Type": TYPES[path.extname(file)] ?? "application/octet-stream" });
    return void createReadStream(file).pipe(response);
  }
  response.setHeader("X-Trace-Id", randomBytes(16).toString("hex"));
  try {
    const result = await answer(request, response);
    if (result === undefined) response.writeHead(204).end();
    else response.writeHead(created(request.method ?? "GET", pathname), { "Content-Type": "application/json" }).end(JSON.stringify(result));
  } catch (e) {
    const refused = e instanceof Refused ? e : new Refused(500, "unexpected", String(e));
    if (!(e instanceof Refused)) console.error(e);
    response.writeHead(refused.status, { "Content-Type": "application/problem+json" });
    const title = { 400: "Bad Request", 401: "Unauthorized", 403: "Forbidden", 404: "Not Found", 409: "Conflict", 422: "Unprocessable Content", 502: "Bad Gateway", 503: "Service Unavailable", 504: "Gateway Timeout" }[refused.status] ?? "Error";
    response.end(JSON.stringify({ type: "about:blank", title, status: refused.status, detail: refused.message, code: refused.code, ...refused.more }));
  }
});
server.listen(port, "127.0.0.1", () => console.log(`mock of Copperbell's API on http://localhost:${port}`));
