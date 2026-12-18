// Canned answers for building the UI without the app. Development only: nothing in src/ imports this, so it is never in
// the bundle. It keeps the contracts' shapes (src/app/types.ts), roles and error codes, in memory, with a small ledger
// and network whose sums come out right.
//
//   npm run dev:mock                   the dev server on 31190, with these answers behind it
//   node dev/mock-server.ts [port]     also serves dist/, as the gateway does (qa/screens uses it)
//
// To see an error, a slow answer or a lost one:
//   POST /__mock/fail   {"path": "/api/wallet", "status": 502, "code": "upstream-unavailable", "service": "..."}  (* at the end: all below; null status: stop)
//   POST /__mock/lose   {"path": "/api/transfers"}    the next request there is done, and its answer dropped
//   POST /__mock/hold   {"path": "/api/wallet", "ms": 2000}     every answer there is late (0: stop)
//   POST /__mock/settle-after {"ms": 2000}, /__mock/kafka {"down": true}, /__mock/books {"unexplained": 100}, /__mock/reset
import { createHash, randomBytes } from "node:crypto";
import { createReadStream, existsSync, readFileSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import path from "node:path";
import type {
  CashOut, Charge, CrowdRun, Difference, Entry, Fact, Faults, LedgerCheck, Movement, MovementKind, NetworkCheck, NetworkEvent, Notification, PaymentMethod, Payout,
  Person, PersonToActAs, TopUp,
} from "../src/app/types.ts";

const port = Number(process.argv[2] ?? 31191);
const dist = path.resolve(import.meta.dirname, "../dist");
const ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
const id = (prefix: string) => prefix + Array.from(randomBytes(24), (b) => ALPHABET[b % 62]).join("");
const ago = (seconds: number) => new Date(Date.now() - seconds * 1000).toISOString();
const now = () => ago(0);
const cents = (n: number) => `${Math.trunc(n / 100)}.${String(n % 100).padStart(2, "0")}`;
const fact = (key: string, text: string): Fact => ({ key, text });

interface Moved {
  id: string;
  kind: MovementKind;
  from: string;
  to: string;
  owner: string;
  amount: number;
  note: string | null;
  reference: string | null;
  occurredAt: string;
}
type Funding = (TopUp | CashOut) & { userId: string; networkId: string | null };
const OWN: Record<string, string> = { "sys:funding": "Money from cards", "sys:on-hold": "On hold for cash-outs", "sys:paid-out": "Paid out to banks" };

interface State {
  people: PersonToActAs[];
  movements: Moved[];
  methods: (PaymentMethod & { userId: string })[];
  funding: Funding[];
  keys: Map<string, { request: string; result: string }>;
  notifications: (Notification & { userId: string })[];
  charges: Charge[];
  payouts: Payout[];
  events: NetworkEvent[];
  faults: Faults;
  runs: CrowdRun[];
  ledger: LedgerCheck | null;
  network: NetworkCheck | null;
  failures: Map<string, { status: number; code: string; service?: string }>;
  losing: Set<string>;
  holding: Map<string, number>;
  settleMs: number;
  kafkaDown: boolean;
  outbox: number;
  unexplained: number;
  timers: Set<ReturnType<typeof setTimeout>>;
}
let s: State;

const later = (ms: number, action: () => void) => {
  const timer = setTimeout(() => {
    s.timers.delete(timer);
    action();
  }, ms);
  s.timers.add(timer);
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
const invalid = (field: string, message: string) => new Refused(400, "invalid-request", "The request is wrong.", { errors: [{ field, message }] });
const found = <T,>(thing: T | undefined): T => {
  if (!thing) throw new Refused(404, "not-found", "There is no such thing.");
  return thing;
};

// ── the ledger ──

const balance = (account: string) => s.movements.reduce((sum, m) => sum + (m.to === account ? m.amount : 0) - (m.from === account ? m.amount : 0), 0);
const person = (userId: string): Person | null => {
  const p = s.people.find((p) => p.userId === userId);
  return p ? { handle: p.handle, name: p.name, kind: p.kind } : null;
};

function move(kind: MovementKind, from: string, to: string, owner: string, amount: number, note: string | null, reference: string | null, at = now()): Moved {
  const m: Moved = { id: id("mv_"), kind, from, to, owner, amount, note, reference, occurredAt: at };
  s.movements.unshift(m);
  if (s.kafkaDown) s.outbox++;
  const text = {
    transfer: `${person(from)?.name} paid you ${cents(amount)}`,
    top_up: `Your top-up of ${cents(amount)} has arrived`,
    cash_out_hold: `${cents(amount)} is on hold for your cash-out`,
    cash_out_paid: `Your cash-out of ${cents(amount)} has been paid to your bank`,
    cash_out_given_back: `Your cash-out of ${cents(amount)} didn't go through; the money is back in your wallet`,
    cash_out_returned: `Your bank sent back ${cents(amount)}; the money is back in your wallet`,
  }[kind];
  s.notifications.unshift({ userId: owner, movementId: m.id, kind, text: note ? `${text} · "${note}"` : text, occurredAt: at, storedAt: new Date(Date.parse(at) + 240).toISOString(), read: false, facts: [fact("notified", "notification stored 240 ms after the money moved")] });
  return m;
}

const seen = (m: Moved, me: string): Movement => ({
  id: m.id, kind: m.kind, amount: m.amount, effect: m.to === me ? m.amount : m.from === me ? -m.amount : 0,
  other: m.kind === "transfer" ? person(m.from === me ? m.to : m.from) : null, note: m.note, reference: m.reference, occurredAt: m.occurredAt,
});
const entries = (m: Moved): Entry[] => [[m.from, -m.amount] as const, [m.to, m.amount] as const].map(([account, amount]) => ({ account: OWN[account] ?? person(account)!.name, amount }));
const concerns = (m: Moved, me: string) => m.owner === me || (m.kind === "transfer" && m.from === me);

// ── top-ups and cash-outs ──

const step = (f: Funding, name: string, movement?: Moved) => f.steps.push({ step: name, at: now(), movementId: movement?.id ?? null });

function announce(type: string, reference: string) {
  const lost = s.faults.quiet || s.faults.loseNextEvent;
  const times = s.faults.repeatNextEvent && !lost ? 2 : 1;
  if (!s.faults.quiet) s.faults.loseNextEvent = false;
  if (!lost) s.faults.repeatNextEvent = false;
  for (let i = 0; i < times; i++) s.events.unshift({ id: id("evt_"), type, reference, state: lost ? "lost" : "delivered", attempts: 1, createdAt: now(), deliveredAt: lost ? null : now() });
  if (lost) s.faults.lostEvents++;
  return !lost;
}

function topUp(userId: string, amount: number, method: PaymentMethod, at = now()): Funding {
  const f: Funding = { id: id("tu_"), userId, networkId: id("ch_"), amount, paymentMethod: method, status: "pending", declineCode: null, learnedBy: null, steps: [{ step: "requested", at, movementId: null }], nextCheckAt: ago(-30), createdAt: at, facts: [fact("asking", "asking the network again soon (question 1)")] };
  s.funding.unshift(f);
  const charge: Charge = { id: f.networkId!, reference: f.id, amount, status: "processing", failureCode: null, createdAt: at, settledAt: null };
  s.charges.unshift(charge);
  return f;
}

function settleTopUp(f: Funding, at = now()) {
  const charge = s.charges.find((c) => c.reference === f.id)!;
  const declined = f.paymentMethod.last4 === "0002";
  if (!declined && s.faults.overchargeNextCard) {
    charge.amount += 100;
    s.faults.overchargeNextCard = false;
  }
  Object.assign(charge, { status: declined ? "failed" : "succeeded", failureCode: declined ? "card_declined" : null, settledAt: at });
  const heard = announce(declined ? "charge.failed" : "charge.succeeded", f.id);
  later(heard ? 0 : s.settleMs, () => {
    f.nextCheckAt = null;
    f.learnedBy = heard ? "event" : "lookup";
    f.facts = [fact("learned", heard ? "outcome learned from an event, then asked to be sure" : "outcome learned by lookup; the event never came")];
    if (declined) Object.assign(f, { status: "declined", declineCode: "card_declined" });
    else if (charge.amount !== f.amount) f.status = "needs_person";
    else {
      step(f, "charged");
      f.status = "credited";
      return step(f, f.status, move("top_up", "sys:funding", f.userId, f.userId, f.amount, null, f.id));
    }
    step(f, f.status);
  });
}

function settleCashOut(f: Funding) {
  const c = f as Funding & CashOut;
  const payout = s.payouts.find((p) => p.reference === f.id)!;
  const no = s.faults.failNextPayout;
  s.faults.failNextPayout = false;
  Object.assign(payout, { status: no ? "failed" : "paid", failureCode: no ? "account_closed" : null, settledAt: now() });
  const heard = announce(no ? "payout.failed" : "payout.paid", f.id);
  const learn = () => {
    if (s.faults.quiet) return later(s.settleMs, learn);
    const moved = move(no ? "cash_out_given_back" : "cash_out_paid", "sys:on-hold", no ? f.userId : "sys:paid-out", f.userId, f.amount, null, f.id);
    Object.assign(c, { status: no ? "given_back" : "paid", failureCode: no ? "account_closed" : null, learnedBy: heard ? "event" : "lookup", nextCheckAt: null });
    c.facts = [fact("learned", heard ? "outcome learned from an event, then asked to be sure" : "outcome learned by lookup; the event never came")];
    step(f, c.status, moved);
  };
  later(heard ? 0 : s.settleMs, learn);
}

const shownFunding = ({ userId: _, networkId: _n, ...rest }: Funding) => rest;

// ── everything from the beginning ──

function reset() {
  s?.timers.forEach(clearTimeout);
  s = {
    people: [], movements: [], methods: [], funding: [], keys: new Map(), notifications: [], charges: [], payouts: [], events: [], runs: [], ledger: null, network: null,
    faults: { quiet: false, loseNextEvent: false, repeatNextEvent: false, failNextPayout: false, overchargeNextCard: false, lostEvents: 0 },
    failures: new Map(), losing: new Set(), holding: new Map(), settleMs: 2000, kafkaDown: false, outbox: 0, unexplained: 0, timers: new Set(),
  };
  const open = (handle: string, name: string, kind: Person["kind"]) => {
    const p = { userId: id("usr_"), handle, name, kind, createdAt: ago(90_000) };
    s.people.unshift(p);
    return p.userId;
  };
  const supplier = open("bean-merchants", "The Bean Merchants", "person");
  const cafe = open("chloes-cafe", "Chloe's Café", "shop");
  const ben = open("ben", "Ben Okafor", "person");
  const ada = open("ada", "Ada Jansen", "person");
  for (const who of [ada, ben]) {
    s.methods.push({ userId: who, id: id("pm_"), kind: "card", brand: "Visa", last4: "4242", createdAt: ago(86_000) }, { userId: who, id: id("pm_"), kind: "bank", brand: "Test Bank", last4: "6789", createdAt: ago(85_000) });
    const at = ago(84_000);
    const f = topUp(who, 10_000, s.methods.find((m) => m.userId === who)!, at);
    Object.assign(s.charges[0], { status: "succeeded", settledAt: at });
    const moved = move("top_up", "sys:funding", who, who, 10_000, null, f.id, at);
    Object.assign(f, { status: "credited", learnedBy: "event", nextCheckAt: null, steps: ["requested", "charged", "credited"].map((name) => ({ step: name, at, movementId: name === "credited" ? moved.id : null })), facts: [] });
  }
  for (let i = 0; i < 27; i++) move("transfer", i % 4 === 3 ? ben : ada, i % 4 === 3 ? ada : i % 2 ? cafe : ben, i % 4 === 3 ? ada : i % 2 ? cafe : ben, 120 + i * 5, i % 3 ? null : `Lunch no. ${i + 1}`, null, ago(80_000 - i * 2000));
  move("transfer", cafe, supplier, supplier, 500, "Coffee beans", null, ago(20_000));
  s.notifications.forEach((n, i) => (n.read = i > 3));
}
reset();

// ── the API ──

function page<T>(all: T[], query: URLSearchParams) {
  const limit = Number(query.get("limit") ?? 25);
  const from = query.get("cursor") ? Number(Buffer.from(query.get("cursor")!, "base64url").toString()) : 0;
  if (!Number.isInteger(from)) throw invalid("cursor", "is not one we gave out");
  return { items: all.slice(from, from + limit), nextCursor: from + limit < all.length ? Buffer.from(String(from + limit)).toString("base64url") : null };
}

interface Asked {
  method: string;
  parts: string[];
  query: URLSearchParams;
  body: any;
  key: string | undefined;
}
type Reply = [status: number, body: unknown];
const ok = (body: unknown): Reply => [200, body];

/** What this key made before, if anything. */
function earlier(me: string, { parts, body, key }: Asked): string | undefined {
  if (!key || !/^[\x21-\x7e]{1,255}$/.test(key)) throw invalid("Idempotency-Key", "is missing");
  if (!Number.isInteger(body?.amount) || body.amount < 1 || body.amount > 1_000_000) throw invalid("amount", "must be 1 to 1000000");
  const before = s.keys.get(`${me} ${parts[0]} ${key}`);
  if (before && before.request !== JSON.stringify(body)) throw new Refused(422, "idempotency-key-reused", "This key was used for another request.");
  return before?.result;
}
const claim = (me: string, { parts, body, key }: Asked, result: string) => s.keys.set(`${me} ${parts[0]} ${key}`, { request: JSON.stringify(body), result });
const short = (me: string) => new Refused(422, "insufficient-funds", `You have ${cents(balance(me))}`, { balance: balance(me) });

function transfer(me: string, asked: Asked): Reply {
  const answer = (m: Moved, replayed: boolean, facts: Fact[]) => ({ movement: seen(m, me), entries: entries(m), replayed, facts });
  const before = earlier(me, asked);
  if (before) {
    const m = s.movements.find((m) => m.id === before)!;
    return ok(answer(m, true, [fact("replayed", `answered from key: first used ${Math.round((Date.now() - Date.parse(m.occurredAt)) / 1000)} s ago, nothing moved`)]));
  }
  const { to, amount, note } = asked.body;
  const payee = s.people.find((p) => p.handle === to);
  if (!payee) throw new Refused(422, "payee-unknown", "Nobody has this handle.");
  if (payee.userId === me) throw new Refused(422, "payee-is-payer", "You can't pay yourself.");
  if (balance(me) < amount) throw short(me);
  const m = move("transfer", me, payee.userId, payee.userId, amount, note ?? null, null);
  claim(me, asked, m.id);
  return [201, answer(m, false, [fact("locked", "locked 2 accounts in id order, waited 3 ms; 2 entries, sum 0; one transaction"), ...(payee.kind === "shop" ? [fact("part", `credited to part 5 of 8 of ${payee.name}'s account: no queue on one row`)] : [])])];
}

async function fund(me: string, asked: Asked, kind: "card" | "bank"): Promise<Reply> {
  const before = earlier(me, asked);
  if (before) return ok(shownFunding(s.funding.find((f) => f.id === before)!));
  const { amount, paymentMethodId } = asked.body;
  const method = s.methods.find((m) => m.id === paymentMethodId && m.userId === me && m.kind === kind);
  if (!method) throw new Refused(422, "payment-method-unusable", `This is not a ${kind} of yours.`);
  const { userId: _, ...shown } = method;
  if (kind === "card") {
    if (amount < 100) throw invalid("amount", "must be at least 100");
    const f = topUp(me, amount, shown);
    claim(me, asked, f.id);
    later(s.settleMs, () => settleTopUp(f));
    return [202, shownFunding(f)];
  }
  if (balance(me) < amount) throw short(me);
  const at = now();
  const f: Funding = { id: id("co_"), userId: me, networkId: id("po_"), amount, paymentMethod: shown, status: "on_hold", failureCode: null, learnedBy: null, steps: [{ step: "requested", at, movementId: null }], nextCheckAt: ago(-30), createdAt: at, facts: [] };
  s.funding.unshift(f);
  claim(me, asked, f.id);
  step(f, "on_hold", move("cash_out_hold", me, "sys:on-hold", me, amount, null, f.id));
  s.payouts.unshift({ id: f.networkId!, reference: f.id, amount, status: "processing", failureCode: null, createdAt: at, settledAt: null });
  later(s.settleMs, () => settleCashOut(f));
  if (s.faults.quiet) {
    await new Promise((r) => setTimeout(r, Math.min(2500, s.settleMs + 300))); // it settles before we give up, as it does there
    f.status = "unconfirmed";
    f.nextCheckAt = ago(-5);
    f.facts = [fact("no-answer", `no answer after 5 s: ${cents(amount)} stays on hold, asking again at ${f.nextCheckAt.slice(11, 19)}`)];
  } else f.status = "sent";
  step(f, f.status);
  return [202, shownFunding(f)];
}

async function personApi(me: string, asked: Asked): Promise<Reply> {
  const { method, parts: [what, one], query, body } = asked;
  const post = method === "POST";
  if (what === "wallet") return ok({ ...person(me), balance: balance(me), onHold: s.funding.filter((f) => f.userId === me && ["on_hold", "sent", "unconfirmed"].includes(f.status)).reduce((sum, f) => sum + f.amount, 0) });
  if (what === "people") return ok(found(s.people.map((p) => person(p.userId)!).find((p) => p.handle === one)));
  if (what === "transfers" && post) return transfer(me, asked);
  if (what === "movements" && !one) return ok(page(s.movements.filter((m) => concerns(m, me)).map((m) => seen(m, me)), query));
  if (what === "movements") {
    const m = found(s.movements.find((m) => m.id === one && concerns(m, me)));
    const related = m.reference ? s.movements.filter((r) => r.reference === m.reference && r !== m).reverse() : [];
    return ok({ movement: seen(m, me), entries: entries(m), related: related.map((r) => ({ movement: seen(r, me), entries: entries(r) })) });
  }
  if (what === "outbox") return ok({ waiting: s.outbox, oldestAt: s.outbox ? ago(12) : null, facts: [fact("outbox", s.outbox ? `notifications behind: ${s.outbox} waiting in the outbox` : "notifications are up to date")] });
  if (what === "payment-methods") {
    const mine = s.methods.filter((m) => m.userId === me);
    const shown = ({ userId: _, ...m }: (typeof mine)[number]) => m;
    if (!post) return ok({ items: mine.map(shown) });
    const test = { "test-card": ["card", "Visa", "4242"], "test-card-declined": ["card", "Visa", "0002"], "test-bank": ["bank", "Test Bank", "6789"] }[body.testToken as string];
    if (!test) throw invalid("testToken", "is not a test token");
    const known = mine.find((m) => m.last4 === test[2]);
    if (known) return ok(shown(known));
    const linked = { userId: me, id: id("pm_"), kind: test[0] as "card" | "bank", brand: test[1], last4: test[2], createdAt: now() };
    s.methods.push(linked);
    return [201, shown(linked)];
  }
  if (what === "top-ups" || what === "cash-outs") {
    const mine = s.funding.filter((f) => f.userId === me && f.id.startsWith(what === "top-ups" ? "tu_" : "co_"));
    if (post) return fund(me, asked, what === "top-ups" ? "card" : "bank");
    return ok(one ? shownFunding(found(mine.find((f) => f.id === one))) : page(mine.map(shownFunding), query));
  }
  if (what === "notifications") {
    const mine = s.notifications.filter((n) => n.userId === me);
    if (post && one === "read") {
      mine.forEach((n) => (n.read = true));
      return [204, undefined];
    }
    return ok({ ...page(mine.map(({ userId: _, ...n }) => n), query), unread: mine.filter((n) => !n.read).length });
  }
  return ok(found(undefined));
}

function booksApi({ method, parts: [, which] }: Asked): Reply {
  const sum = (kind: MovementKind) => s.movements.filter((m) => m.kind === kind).reduce((total, m) => total + m.amount, 0);
  if (which === "ledger") {
    if (method === "GET") return ok({ check: s.ledger });
    const none = { count: 0, ids: [] };
    const peopleHold = s.people.reduce((total, p) => total + balance(p.userId), 0);
    s.ledger = { id: (s.ledger?.id ?? 0) + 1, startedAt: now(), finishedAt: now(), addsUp: true, movements: s.movements.length, outOfBalance: none, differing: none, total: 0, accounts: Object.entries(OWN).map(([account, name]) => ({ name, balance: balance(account) })), peopleHold };
    return ok(s.ledger);
  }
  const difference = (f: Funding, why: Difference["why"]): Difference => {
    const charge = s.charges.find((c) => c.reference === f.id);
    const payout = s.payouts.find((p) => p.reference === f.id);
    return { kind: charge ? "top_up" : "cash_out", reference: f.id, there: charge ? (charge.status === "succeeded" ? charge.amount : 0) : payout?.status === "paid" ? payout.amount : 0, here: f.amount, booked: 0, why, since: f.createdAt };
  };
  const needsPerson = s.funding.filter((f) => f.status === "needs_person").map((f) => difference(f, "needs_person"));
  if (method === "GET") return ok({ check: s.network, needsPerson });
  const open = s.funding.filter((f) => ["pending", "requested", "on_hold", "sent", "unconfirmed"].includes(f.status));
  const held = -(sum("cash_out_paid") + sum("cash_out_given_back")) + sum("cash_out_hold");
  const unknown: Difference[] = s.unexplained ? [{ kind: "cash_out", reference: id("co_"), there: s.unexplained, here: 0, booked: 0, why: "unexplained", since: null }] : [];
  s.network = {
    id: (s.network?.id ?? 0) + 1, startedAt: now(), finishedAt: now(), agrees: s.unexplained === 0, unexplained: s.unexplained,
    charged: { there: s.charges.filter((c) => c.status === "succeeded").reduce((total, c) => total + c.amount, 0), here: sum("top_up") },
    paidOut: { there: s.payouts.filter((p) => p.status === "paid").reduce((total, p) => total + p.amount, 0) + s.unexplained, here: sum("cash_out_paid") - sum("cash_out_returned") },
    onHold: { ledger: held, openCashOuts: open.filter((f) => f.id.startsWith("co_")).reduce((total, f) => total + f.amount, 0) },
    differences: [...unknown, ...needsPerson, ...open.map((f) => difference(f, "in_progress"))],
  };
  return ok(s.network);
}

/** One customer for all of them. */
function crowdsMoney(): string {
  const known = s.people.find((p) => p.handle === "crowd-1");
  if (known) return known.userId;
  const userId = id("usr_");
  s.people.push({ userId, handle: "crowd-1", name: "Customer 1", kind: "person", createdAt: now() });
  const f = topUp(userId, 2000, { id: id("pm_"), kind: "card", brand: "Visa", last4: "4242", createdAt: now() });
  settleTopUp(f);
  return userId;
}

function demoApi({ method, parts: [, who, what, one, more], query, body }: Asked): Reply {
  if (who === "network" && what === "faults") return ok(method === "PUT" ? Object.assign(s.faults, body) : s.faults);
  if (who === "network" && what === "lost-events") {
    const lost = s.events.filter((e) => e.state === "lost");
    lost.forEach((e) => Object.assign(e, { state: "delivered", attempts: 2, deliveredAt: now() }));
    s.faults.lostEvents = 0;
    return ok({ sent: lost.length });
  }
  if (who === "network" && what === "records") {
    const of = <T extends { reference: string }>(all: T[]) => (query.get("reference") ? all.filter((x) => x.reference === query.get("reference")) : all.slice(0, 50));
    return ok({ charges: of(s.charges), payouts: of(s.payouts), events: of(s.events) });
  }
  if (who === "network" && what === "payouts" && more === "send-back") {
    const payout = found(s.payouts.find((p) => p.id === one));
    if (payout.status !== "paid") throw new Refused(409, "payout-not-paid", "Only a paid payout can be sent back.");
    Object.assign(payout, { status: "returned", failureCode: "account_closed" });
    announce("payout.returned", payout.reference);
    const f = s.funding.find((f) => f.id === payout.reference)!;
    later(s.settleMs, () => {
      const moved = move("cash_out_returned", "sys:paid-out", f.userId, f.userId, f.amount, null, f.id);
      Object.assign(f, { status: "returned", failureCode: "account_closed", learnedBy: "event" });
      step(f, "returned", moved);
    });
    return ok(payout);
  }
  if (who === "crowd") {
    if (method === "GET") return ok(one ? found(s.runs.find((r) => r.id === one)) : { items: s.runs.slice(0, 10) });
    if (s.runs.some((r) => !r.endedAt)) throw new Refused(409, "crowd-busy", "The crowd is busy with another run.");
    const rush = body.kind === "lunch_rush";
    const handles: string[] = rush ? [body.shop] : body.people;
    const people = handles.map((h) => found(s.people.find((p) => p.handle === h)));
    if (rush && people[0].kind !== "shop") throw invalid("shop", "is not a shop");
    const run: CrowdRun = {
      id: id("run_"), kind: body.kind, state: "preparing", shop: rush ? body.shop : null, people: rush ? [] : handles, startedAt: now(), firstPaymentAt: null, endedAt: null, error: null,
      told: { payments: 0, paid: 0, paidAmount: 0, repeated: 0, refused: 0, failed: 0, waiting: 0, givenUp: 0, retries: 0 }, ledger: null,
    };
    s.runs.unshift(run);
    let round = 0;
    const [payer, payee] = rush ? [crowdsMoney(), people[0].userId] : people.map((p) => p.userId);
    const pay = () => {
      run.firstPaymentAt ??= now();
      run.state = "paying";
      const paid = 50 * (rush ? 1 : 100);
      for (let i = 0; i < 50; i++) {
        const [from, to] = rush || i % 2 ? [payer, payee] : [payee, payer];
        move("transfer", from, to, to, rush ? 1 : 100, null, null);
      }
      run.told = { ...run.told, payments: run.told.paid + 90, paid: run.told.paid + 50, paidAmount: run.told.paidAmount + paid, waiting: 40 };
      run.ledger = { received: rush ? run.told.paidAmount : 0, agrees: true };
      if (++round < 4) later(s.settleMs / 4, pay);
      else {
        run.told = { ...run.told, payments: run.told.paid, waiting: 0, ...(rush ? { repeated: 3, retries: 5 } : {}) };
        Object.assign(run, { state: "done", endedAt: now() });
      }
    };
    later(s.settleMs / 4, pay);
    return [202, run];
  }
  return ok(found(undefined));
}

function control(what: string, body: any): Reply {
  if (what === "reset") reset();
  else if (what === "fail") body.status ? s.failures.set(body.path, body) : s.failures.delete(body.path);
  else if (what === "lose") s.losing.add(body.path);
  else if (what === "hold") body.ms ? s.holding.set(body.path, body.ms) : s.holding.delete(body.path);
  else if (what === "settle-after") s.settleMs = body.ms;
  else if (what === "kafka") {
    s.kafkaDown = body.down;
    if (!body.down) s.outbox = 0;
  }
  else if (what === "books") s.unexplained = body.unexplained;
  else if (what === "forget") s.people = s.people.filter((p) => p.handle !== body.handle);
  else throw new Refused(404, "not-found", "No such control.");
  return ok({});
}

async function answer(request: IncomingMessage): Promise<Reply> {
  const at = new URL(request.url ?? "/", "http://mock");
  let text = "";
  for await (const chunk of request) text += chunk;
  const body = text ? JSON.parse(text) : undefined;
  if (at.pathname.startsWith("/__mock/")) return control(at.pathname.slice("/__mock/".length), body);

  const asked: Asked = { method: request.method ?? "GET", parts: at.pathname.split("/").slice(2), query: at.searchParams, body, key: request.headers["idempotency-key"] as string | undefined };
  const [what, one] = asked.parts;
  if (at.pathname === "/webhooks/payments") throw new Refused(400, "signature-invalid", "The signature is missing, wrong or too old."); // nobody signs here
  const failure = s.failures.get(at.pathname) ?? [...s.failures].find(([p]) => p.endsWith("*") && at.pathname.startsWith(p.slice(0, -1)))?.[1];
  if (failure) throw new Refused(failure.status, failure.code, `${failure.service ?? "The service"} could not be reached.`, failure.service ? { service: failure.service } : {});

  if (what === "meta") return ok({ app: "digital-wallet", name: "Pennywell", environment: "mock", jaegerUrl: "http://localhost:31130", lessonUrl: "https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/system-designs/digital-wallet", apiDocs: "/swagger-ui.html", demo: true, accountSwitcher: true });
  if (what === "system") {
    const down = [...s.failures.values()].flatMap((f) => (f.service ? [f.service] : []));
    return ok({ status: down.length ? "DEGRADED" : "UP", services: Object.fromEntries(["gateway", "wallet-service", "funding-service", "notification-service", "outside-world"].map((n) => [n, down.includes(n) ? "DOWN" : "UP"])) });
  }
  if (what === "switcher") {
    const q = asked.query.get("q") ?? "";
    return ok({ items: s.people.filter((p) => p.handle.startsWith(q) && (q.startsWith("crowd-") || !p.handle.startsWith("crowd-"))).sort((a, b) => Number(b.handle === q) - Number(a.handle === q)).slice(0, 50) });
  }
  if (what === "people" && !one) {
    if (!/^[a-z0-9-]{3,30}$/.test(body.handle)) throw invalid("handle", "must be 3 to 30 small letters, digits or dashes");
    if (s.people.some((p) => p.handle === body.handle)) throw new Refused(409, "handle-taken", "Somebody has this handle already.");
    const p: PersonToActAs = { userId: id("usr_"), handle: body.handle, name: body.name, kind: body.kind, createdAt: now() };
    s.people.unshift(p);
    return [201, p];
  }
  if (what === "demo") return demoApi(asked);

  const me = request.headers["x-acting-as"] as string | undefined;
  if (!me || !/^(operator|usr_[0-9A-Za-z]{24})$/.test(me)) throw new Refused(401, "not-signed-in", "Choose who you are first.");
  if ((what === "books") !== (me === "operator")) throw new Refused(403, "wrong-role", "This isn't for you.");
  if (what === "books") return booksApi(asked);
  if (!person(me)) throw new Refused(401, "person-unknown", "Nobody has this account.");
  return personApi(me, asked);
}

const TITLES: Record<number, string> = { 400: "Bad Request", 401: "Unauthorized", 403: "Forbidden", 404: "Not Found", 409: "Conflict", 422: "Unprocessable Content", 500: "Internal Server Error", 502: "Bad Gateway", 503: "Service Unavailable", 504: "Gateway Timeout" };
const TYPES: Record<string, string> = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };

/** The gateway's (PagePolicy): the page's own script by its hash, and nothing from anywhere else. */
function policy(page: string): string {
  const own = [...page.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map((m) => ` 'sha256-${createHash("sha256").update(m[1]).digest("base64")}'`).join("");
  return `default-src 'self'; script-src 'self'${own}; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`;
}

/** A file of dist/, or the page: its screens have addresses of their own, as at the gateway. */
function file(pathname: string, response: ServerResponse) {
  const asked = path.join(dist, pathname);
  const isFile = asked.startsWith(dist + path.sep) && path.extname(asked) !== "" && existsSync(asked);
  if (!isFile && path.extname(asked)) return void response.writeHead(404).end();
  const shown = isFile ? asked : path.join(dist, "index.html");
  if (!existsSync(shown)) return void response.writeHead(404).end("npm run build first");
  response.writeHead(200, { "Content-Type": TYPES[path.extname(shown)] ?? "application/octet-stream", ...(isFile ? {} : { "Content-Security-Policy": policy(readFileSync(shown, "utf8")) }) });
  createReadStream(shown).pipe(response);
}

const server = createServer(async (request, response) => {
  const { pathname } = new URL(request.url ?? "/", "http://mock");
  if (!/^\/(api|__mock|webhooks)\//.test(pathname)) return file(pathname, response);
  response.setHeader("X-Trace-Id", randomBytes(16).toString("hex"));
  let reply: Reply;
  let type = "application/json";
  try {
    reply = await answer(request);
  } catch (e) {
    const refused = e instanceof Refused ? e : new Refused(500, "unexpected", String(e));
    if (!(e instanceof Refused)) console.error(e);
    type = "application/problem+json";
    reply = [refused.status, { type: "about:blank", title: TITLES[refused.status] ?? "Error", status: refused.status, detail: refused.message, code: refused.code, ...refused.more }];
  }
  // As it was when it was asked, however late it is sent.
  const [status, body] = reply;
  const text = body === undefined ? "" : JSON.stringify(body);
  const held = s.holding.get(pathname);
  if (held) await new Promise((r) => setTimeout(r, held));
  if (s.losing.delete(pathname)) {
    // Cut off in the middle. A connection that is closed before the first byte makes a browser send the request again by
    // itself, a POST too.
    response.writeHead(status, { "Content-Type": type, "Content-Length": text.length + 100 });
    return void response.write(text.slice(0, 10), () => setTimeout(() => request.socket.destroy(), 50));
  }
  response.writeHead(status, text ? { "Content-Type": type } : {}).end(text);
});
server.listen(port, "127.0.0.1", () => console.log(`mock of Pennywell's API on http://localhost:${port}`));
