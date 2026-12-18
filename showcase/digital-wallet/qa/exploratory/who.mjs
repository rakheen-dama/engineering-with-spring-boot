// People for the exploratory scripts that try to lose, make or misplace money.
import { http, sleep, sql } from "./lib.mjs";

let n = 0;
const run = Date.now().toString(36);
export const uid = () => crypto.randomUUID().replaceAll("-", "");
export const OPEN = ["pending", "requested", "on_hold", "sent", "unconfirmed"];
export const faults = (change) => http("PUT", "/api/demo/network/faults", { body: change });
export const NONE = { quiet: false, loseNextEvent: false, repeatNextEvent: false, failNextPayout: false, overchargeNextCard: false };
export const records = async (reference) => (await http("GET", `/api/demo/network/records?reference=${reference}`)).json;
export const deadlocks = () => sql("wallet", "SELECT deadlocks n FROM pg_stat_database WHERE datname = 'wallet'")[0].n;

export class Person {
  static async open(name, balance = 0, kind = "person") {
    const r = await http("POST", "/api/people", { body: { handle: `x-${run}-${++n}`, name, kind } });
    if (r.status !== 201) throw new Error(`open: ${r.status} ${r.text}`);
    const p = Object.assign(new Person(), r.json);
    const link = async (testToken) => { const l = await http("POST", "/api/payment-methods", { as: p.userId, key: uid(), body: { testToken } }); if (l.status >= 300 || !l.status) throw new Error(`link: ${l.status} ${l.text}`); return l.json.id; };
    p.card = await link("test-card");
    p.bank = await link("test-bank");
    if (balance) { const t = await p.topUp(balance); const s = await p.ended("top-ups", t.json.id); if (s.status !== "credited") throw new Error(`top-up: ${s.status}`); }
    return p;
  }
  as(method, path, options = {}) { return http(method, path, { as: this.userId, ...options }); }
  pay(to, amount, key = uid(), more = {}) { return this.as("POST", "/api/transfers", { key, body: { to: to.handle, amount, ...more } }); }
  topUp(amount, key = uid()) { return this.as("POST", "/api/top-ups", { key, body: { paymentMethodId: this.card, amount } }); }
  cashOut(amount, key = uid()) { return this.as("POST", "/api/cash-outs", { key, body: { paymentMethodId: this.bank, amount } }); }
  async wallet() { return (await this.as("GET", "/api/wallet")).json; }
  async one(kind, id) { return (await this.as("GET", `/api/${kind}/${id}`)).json; }
  /** Straight from the tables. */
  row() { return sql("wallet", `SELECT a.id, sum(b.amount)::bigint amount, min(b.amount)::bigint least FROM accounts a JOIN balances b ON b.account_id = a.id WHERE a.user_id = '${this.userId}' GROUP BY a.id`)[0]; }
  cashOuts() { return sql("funding", `SELECT id, amount, status, learned_by FROM cash_outs WHERE user_id = '${this.userId}'`); }
  topUps() { return sql("funding", `SELECT id, amount, status, learned_by FROM top_ups WHERE user_id = '${this.userId}'`); }
  async ended(kind, id, seconds = 150) {
    for (const until = Date.now() + seconds * 1000; ;) {
      const r = await this.as("GET", `/api/${kind}/${id}`);
      if (r.status === 200 && !OPEN.includes(r.json.status) || Date.now() > until) return r.json ?? { status: `unread ${r.status}` };
      await sleep(250);
    }
  }
}
/** The same request until an answer says what happened. */
export async function insist(send, seconds = 120) {
  const answers = [];
  for (const until = Date.now() + seconds * 1000; ;) {
    const r = await send();
    answers.push(`${r.status}${r.code ? ` ${r.code}` : ""}`);
    if (r.status && r.status < 500 || Date.now() > until) return Object.assign(r, { answers });
    await sleep(1000);
  }
}
