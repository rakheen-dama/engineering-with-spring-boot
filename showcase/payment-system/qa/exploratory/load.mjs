// A small steady load of customers who behave as the contract asks: one idempotency key per payment, the same request
// sent again (newly signed) until there is an answer, after the answer's Retry-After or 1, 2, 4 ... 10 s, and no second
// charge while the first is unknown. Beside it, what a person would see: the dashboard's calls, once a second.
import { Merchant, Staff, http, sleep, tally } from "./lib.mjs";

export class Load {
  done = []; calls = []; looks = []; stopped = false; running = new Set();
  constructor(perSecond = 5) { this.perSecond = perSecond; this.merchant = new Merchant(); this.began = Date.now(); }
  at() { return Math.round((Date.now() - this.began) / 1000); }
  async start() {
    this.demo = await Staff.in("demo"); this.operator = await Staff.in("operator");
    this.began = Date.now();
    this.loop = (async () => { while (!this.stopped) { const p = this.customer(); this.running.add(p); p.finally(() => this.running.delete(p)); await sleep(1000 / this.perSecond); } })();
    this.watch = (async () => { while (!this.stopped) { await this.look(); await sleep(1000); } })();
    return this;
  }
  async look() {
    const ask = async (who, path) => { const at = this.at(), r = await who.call("GET", path, undefined, {}, 20_000); this.looks.push({ at, path, answer: `${r.status}${r.code ? ` ${r.code}` : ""}`, ms: r.ms }); return r; };
    const health = http("GET", "/api/system/health", { timeout: 20_000 }).then((r) => { const down = Object.entries(r.json?.services ?? {}).filter(([, s]) => s !== "UP").map(([n]) => n).join("+"); this.looks.push({ at: this.at(), path: "health", answer: r.status === 200 ? down || "all UP" : `${r.status} ${r.code}`, ms: r.ms }); });
    await Promise.all([health, ask(this.demo, "/api/payments"), ask(this.demo, "/api/balance"), ask(this.operator, "/api/operator/ledger"),
      ask(this.demo, "/api/change-stream").then((r) => { if (r.json?.state) this.looks.at(-1).answer = `200 ${r.json.state}`; })]);
  }
  /** Sends until something final comes back: not a 5xx, not a broken connection, not "still running". */
  async insist(what, send, until) {
    for (let wait = 1; ; wait = Math.min(10, wait * 2)) {
      const at = this.at(), r = await send();
      this.calls.push({ at, what, answer: r.status === 201 || r.status === 200 ? "ok" : `${r.status} ${r.code ?? r.text.slice(0, 40)}`, ms: r.ms });
      if (r.status && r.status < 500 && r.code !== "idempotency-key-in-use") return r;
      if (Date.now() > until) return r;
      await sleep(Math.max(wait, Number(r.headers.get("Retry-After") ?? 0)) * 1000 * (0.75 + Math.random() / 2));
    }
  }
  async customer() {
    const started = Date.now(), until = started + 180_000, key = crypto.randomUUID(), m = this.merchant, amount = 100 + Math.floor(Math.random() * 900);
    const one = { at: this.at(), amount };
    this.done.push(one);
    const made = await this.insist("create", () => m.call("POST", "/v1/payment-intents", { amount, currency: "usd", description: "load" }, `c-${key}`), until);
    one.payment = made.json?.id;
    if (made.status !== 201) { one.end = `create ${made.status} ${made.code}`; return; }
    let token;
    while (!token && Date.now() < until) { const at = this.at(); try { token = await m.token(); } catch (e) { this.calls.push({ at, what: "token", answer: e.message, ms: 0 }); await sleep(1000); } }
    if (!token) { one.end = "no token"; return; }
    const charged = await this.insist("charge", () => m.charge(one.payment, token, key), until);
    let status = charged.json?.status ?? `${charged.status} ${charged.code}`;
    one.first = status;
    while (["unknown", "pending"].includes(status) && Date.now() < until) { await sleep(1000); const r = await m.get(one.payment); status = r.json?.transactions?.at(-1)?.status ?? status; }
    one.end = status; one.took = (Date.now() - started) / 1000;
  }
  async finish() {
    this.stopped = true;
    await Promise.all([this.loop, this.watch, ...this.running]);
    const took = this.done.filter((d) => d.took).map((d) => d.took).sort((a, b) => a - b);
    console.log(`\n${this.done.length} customers: first answer ${tally(this.done.map((d) => d.first ?? "none"))}; in the end ${tally(this.done.map((d) => d.end))}`);
    console.log(`time to the final outcome: median ${took[took.length >> 1]?.toFixed(1)} s, longest ${took.at(-1)?.toFixed(1)} s`);
    this.table("merchants' calls that didn't go through", this.calls.filter((c) => c.answer !== "ok"), (c) => `${c.what}: ${c.answer}`);
    this.table("the dashboard", this.looks, (l) => `${l.path}: ${l.answer}`);
  }
  table(title, list, name) {
    console.log(`${title}:`);
    const rows = {};
    for (const l of list) { const r = (rows[name(l)] ??= { n: 0, from: l.at, to: l.at, ms: 0 }); r.n++; r.from = Math.min(r.from, l.at); r.to = Math.max(r.to, l.at); r.ms = Math.max(r.ms, l.ms); }
    for (const [k, r] of Object.entries(rows).sort((a, b) => a[0].localeCompare(b[0]))) console.log(`  ${String(r.n).padStart(4)}× ${k}   (t=${r.from}..${r.to} s, slowest ${r.ms} ms)`);
    if (!list.length) console.log("  none");
  }
}
