// A small steady load of people who behave as the contract asks: one idempotency key per payment, top-up and cash-out, and
// the same request again until an answer says what happened, after its Retry-After or 1, 2, 4 ... 10 s. Each opens an account,
// tops up, pays somebody and cashes out. Beside it, once a second, what somebody looking at the screens would see.
import { http, sleep, tally } from "./lib.mjs";

export class Load {
  done = []; calls = []; looks = []; stopped = false; running = new Set();
  constructor(perSecond) { this.perSecond = perSecond; }
  at() { return Math.round((Date.now() - this.began) / 1000); }
  async start() {
    this.began = Date.now();
    const shop = await http("POST", "/api/people", { body: { handle: `load-${this.began}`, name: "The shop", kind: "shop" } });
    if (shop.status !== 201) throw new Error(`no shop: ${shop.status} ${shop.code}`);
    this.shop = shop.json;
    this.loop = (async () => { for (let next = Date.now(); !this.stopped; next += 1000 / this.perSecond) { const p = this.person(); this.running.add(p); p.finally(() => this.running.delete(p)); await sleep(Math.max(0, next - Date.now())); } })();
    this.watch = (async () => { while (!this.stopped) { await this.look(); await sleep(1000); } })();
    return this;
  }
  async look() {
    const ask = async (as, path) => { const at = this.at(), r = await http("GET", path, { as, timeout: 27_000 }); this.looks.push({ at, path, answer: `${r.status}${r.code ? ` ${r.code}` : ""}`, ms: r.ms }); };
    const health = async () => { const at = this.at(), r = await http("GET", "/api/system/health", { timeout: 27_000 }); this.looks.push({ at, path: "health", answer: r.status === 200 ? Object.entries(r.json.services).filter(([, s]) => s !== "UP").map(([n]) => n).join("+") || "all UP" : `${r.status} ${r.code}`, ms: r.ms }); };
    await Promise.all([health(), ask(this.shop.userId, "/api/wallet"), ask(this.shop.userId, "/api/movements"), ask(this.shop.userId, "/api/cash-outs"), ask(this.shop.userId, "/api/notifications"), ask("operator", "/api/books/ledger")]);
  }
  /** Sends until an answer says what happened. */
  async insist(what, request, until) {
    for (let wait = 1; ; wait = Math.min(10, wait * 2)) {
      const at = this.at(), r = await http("POST", request.path, request);
      this.calls.push({ at, what, answer: r.status >= 200 && r.status < 300 ? "ok" : `${r.status} ${r.code ?? r.text.slice(0, 40)}`, ms: r.ms });
      if (r.status && r.status < 500 || Date.now() > until) return r;
      await sleep(Math.max(wait, r.retryAfter) * 1000 * (0.75 + Math.random() / 2));
    }
  }
  async follow(as, path, until) {
    for (;;) {
      const r = await http("GET", path, { as });
      // An error says "status" too: the HTTP one. It isn't how the top-up ended.
      const status = r.status === 200 ? r.json.status : `unread (${r.status})`;
      if (r.status === 200 && !["pending", "requested", "on_hold", "sent", "unconfirmed"].includes(status) || Date.now() > until) return status;
      await sleep(1000);
    }
  }
  async person() {
    const started = Date.now(), until = started + 240_000, one = { at: this.at() }, id = crypto.randomUUID().slice(0, 13);
    this.done.push(one);
    const step = async (what, path, as, body) => { const r = await this.insist(what, { path, as, key: `${what}-${id}`, body }, until); if (r.status >= 300 || !r.status) throw new Error(`${what}: ${r.status} ${r.code}`); return r.json; };
    try {
      // A handle that is taken is our own, from a try whose answer was lost.
      const opened = await this.insist("open", { path: "/api/people", body: { handle: `p-${id}`, name: "Somebody", kind: "person" } }, until);
      const as = opened.json?.userId ?? (await http("GET", `/api/switcher/people?q=p-${id}`)).json?.items?.[0]?.userId;
      if (!as) throw new Error(`open: ${opened.status} ${opened.code}`);
      const card = await step("link", "/api/payment-methods", as, { testToken: "test-card" }), bank = await step("link", "/api/payment-methods", as, { testToken: "test-bank" });
      const topUp = await step("top-up", "/api/top-ups", as, { paymentMethodId: card.id, amount: 1000 });
      const credited = await this.follow(as, `/api/top-ups/${topUp.id}`, until);
      if (credited !== "credited") throw new Error(`top-up ${credited}`);
      await step("pay", "/api/transfers", as, { to: this.shop.handle, amount: 300 });
      const cashOut = await step("cash-out", "/api/cash-outs", as, { paymentMethodId: bank.id, amount: 700 });
      const paid = await this.follow(as, `/api/cash-outs/${cashOut.id}`, until);
      one.end = `cash-out ${paid}`;
      one.took = (Date.now() - started) / 1000;
    } catch (e) { one.end = e.message; }
  }
  async finish() {
    this.stopped = true;
    await Promise.all([this.loop, this.watch, ...this.running]);
    const took = this.done.filter((d) => d.took).map((d) => d.took).sort((a, b) => a - b);
    console.log(`\n${this.done.length} people: ${tally(this.done.map((d) => d.end))}`);
    console.log(`time for all of it: median ${took[took.length >> 1]?.toFixed(1)} s, longest ${took.at(-1)?.toFixed(1)} s`);
    this.table("calls that moved or might have moved money, and weren't answered with a yes", this.calls.filter((c) => c.answer !== "ok"), (c) => `${c.what}: ${c.answer}`);
    this.table("the screens", this.looks, (l) => `${l.path}: ${l.answer}`);
  }
  table(title, list, name) {
    console.log(`${title}:`);
    const rows = {};
    for (const l of list) { const r = (rows[name(l)] ??= { n: 0, from: l.at, to: l.at, ms: 0 }); r.n++; r.from = Math.min(r.from, l.at); r.to = Math.max(r.to, l.at); r.ms = Math.max(r.ms, l.ms); }
    for (const [k, r] of Object.entries(rows).sort((a, b) => a[0].localeCompare(b[0]))) console.log(`  ${String(r.n).padStart(4)}× ${k}   (t=${r.from}..${r.to} s, slowest ${r.ms} ms)`);
    if (!list.length) console.log("  none");
  }
}
