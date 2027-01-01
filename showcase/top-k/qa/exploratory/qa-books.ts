import { createHmac, randomUUID } from "node:crypto";
import { spawn, type ChildProcess } from "node:child_process";
import { Agent, request } from "node:http";
import { setTimeout as sleep } from "node:timers/promises";
import { deskPassKey, K3D } from "../support/env.ts";

// The independent QA's own books. Nothing of support/truth.ts or board-watch.ts is used: what was handed in, when it was answered, and for EVERY
// answer of the board, a title, a sheet and for every look into the shards whether it is true:
//   at least  every loan whose 202 says an acceptedAt before the answer's countedUpTo,
//   at most   every loan that had been sent by then.

export const HOST = { host: "127.0.0.1", port: K3D ? 38080 : 31100 };
/** What the Host header says: on k3d the Gateway goes by it. */
export const NAMED = `${K3D ? "top-k.localhost" : HOST.host}:${HOST.port}`;
const KEY = deskPassKey();
export const pass = (desk: string) => `${desk}.${createHmac("sha256", KEY).update(`desk-pass:v1:${desk}`).digest("base64url")}`;
export const MIN = 60_000, H = 60 * MIN, D = 24 * H;
export const say = (text: string) => console.log(`${new Date().toISOString().slice(11, 23)} ${text}`);

export interface Reply { status: number; body: any; text: string; headers: Record<string, any>; sent: number; got: number }
/** Never fails; status 0 is no answer. */
export function ask(method: string, path: string, { body, headers = {}, ms = 10_000, agent }: { body?: string | Buffer; headers?: Record<string, string>; ms?: number; agent?: Agent } = {}): Promise<Reply> {
  const sent = Date.now();
  return new Promise((ok) => {
    const none = (e: Error) => ok({ status: 0, body: null, text: e.message, headers: {}, sent, got: Date.now() });
    const r = request({ ...HOST, method, path, agent: agent ?? false, signal: AbortSignal.timeout(ms), headers: { Host: NAMED, ...(body !== undefined ? { "Content-Type": "application/json", "Content-Length": String(Buffer.byteLength(body)) } : {}), ...headers } }, (a) => {
      const parts: Buffer[] = [];
      a.on("data", (d) => parts.push(d)).on("error", none).on("end", () => {
        const text = Buffer.concat(parts).toString();
        let json = null;
        try { json = JSON.parse(text); } catch { /* not JSON */ }
        ok({ status: a.statusCode!, body: json, text, headers: a.headers, sent, got: Date.now() });
      });
    });
    r.on("error", none);
    r.end(body);
  });
}

/** `n` loans of a title at one time. */
export interface Lot { title: string; at: number; n: number }
export interface Handed { key: string; desk: string; lots: Lot[]; text: string; sent: number; accepted?: number; got?: number; tries: number }
type Span = [from: number, to: number];
const WINDOWS = ["last-60-minutes", "today", "this-month", "ever"] as const;

/** London in winter is UTC: these checks are for January. */
function span(window: string, computedAt: number): Span {
  const d = new Date(computedAt);
  if (d.getUTCMonth() > 1 && d.getUTCMonth() < 10) throw new Error("these books know London's winter only");
  if (window === "last-60-minutes") { const m = Math.floor(computedAt / MIN) * MIN; return [m - 59 * MIN, m + MIN]; }
  if (window === "today") { const t = Math.floor(computedAt / D) * D; return [t, t + D]; }
  if (window === "this-month") return [Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), 1), Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 1)];
  return [-Infinity, Infinity];
}
const iso = (t: number) => (Number.isFinite(t) ? new Date(t).toISOString().slice(0, 23) : "-");

interface Claim { what: string; got: number; upTo: number; span: Span; counts: Map<string, number>; /** A list may leave out who has no more loans than this; Infinity: it is about the titles it names alone. */ floor: number; revision: number; later?: number; total?: number; base?: string }

export class Books {
  readonly handed: Handed[] = [];
  readonly claims: Claim[] = [];
  readonly wrong: string[] = [];
  readonly odd = new Map<string, number>();
  readonly answers = new Map<string, number>();
  slowest = { in: 0, board: 0 };
  private on = true;
  private loops: Promise<unknown>[] = [];
  private children: ChildProcess[] = [];
  readonly titles: string[];
  readonly prefix: string;
  /** What the sheets and boards had of other people's loans before. */
  private base = new Map<string, { loans: number; later: number }>();
  private seen = new Map<string, { revision: number; upTo: number }>();

  constructor(name: string, titles = 16) {
    this.prefix = `qi-${name}-${Date.now().toString(36)}-`;
    this.titles = Array.from({ length: titles }, (_, i) => `${this.prefix}${i.toString(36)}${i % 2 ? "Z" : ":_"}`);
  }
  complain(text: string) { if (this.wrong.length < 400) this.wrong.push(text); }
  private note(map: Map<string, number>, what: string) { map.set(what, (map.get(what) ?? 0) + 1); }

  // ── handing in ──
  seal(desk: string, lots: Lot[], key: string = randomUUID()): Handed {
    const loans = lots.flatMap((l) => Array.from({ length: l.n }, () => ({ titleId: l.title, loanedAt: new Date(l.at).toISOString() })));
    return { key, desk, lots, text: JSON.stringify({ loans }), sent: 0, tries: 0 };
  }
  async send(h: Handed, agent?: Agent, ms = 10_000) {
    if (!h.sent) { h.sent = Date.now(); this.handed.push(h); }
    h.tries++;
    const a = await ask("POST", "/v1/loans", { body: h.text, headers: { Authorization: `Bearer ${pass(h.desk)}`, "Idempotency-Key": h.key }, agent, ms });
    this.note(this.answers, `${a.status} ${a.body?.code ?? (a.status === 202 ? "" : a.text.slice(0, 40))}`.trim());
    this.slowest.in = Math.max(this.slowest.in, a.got - a.sent);
    if (a.status === 202) {
      const at = Date.parse(a.body.acceptedAt);
      if (h.accepted === undefined) { h.accepted = at; h.got = a.got; } // the first 202 is the promise
      if (at > a.got + 250 || at < h.sent - 250) this.complain(`acceptedAt ${iso(at)} isn't between sending ${iso(h.sent)} and answer ${iso(a.got)}`); // 250 ms: Docker's virtual machine has a clock of its own
    } else if (![0, 502, 503, 504, 408].includes(a.status)) this.complain(`handing in: ${a.status} ${a.text.slice(0, 200)}`);
    return a;
  }
  /** Forty desks; each seals what it has lent every two seconds and sends its requests one after the other, as the contract says; `loans` a second in all. */
  lend(loans: number, until: () => boolean, desks = 40): Promise<void> {
    const began = Date.now();
    return Promise.all(Array.from({ length: desks }, async (_, d) => {
      const agent = new Agent({ keepAlive: true, maxSockets: 1 });
      const waiting: Handed[] = [];
      let next = began + (d * 2000) / desks, sealing = true;
      const sealer = (async () => {
        while (!until()) {
          await sleep(Math.max(0, next - Date.now()));
          next += 2000;
          const n = Math.round((loans * 2) / desks);
          for (let left = n; left > 0; left -= 500) waiting.push(this.seal(`qa-${d + 1}`, this.mix(Math.min(500, left))));
        }
        sealing = false;
      })();
      while (sealing || waiting.length) {
        const h = waiting[0];
        if (!h) { await sleep(20); continue; }
        const a = await this.send(h, agent);
        if (a.status === 202) waiting.shift(); else await sleep(700 + Math.random() * 600);
      }
      await sealer;
      agent.destroy();
    })).then(() => {});
  }
  /** Mostly now; some hours and days ago, some about to leave the last hour, some half a minute ahead. */
  private mix(n: number): Lot[] {
    const now = Date.now(), lots = new Map<string, Lot>();
    const today = Math.floor(now / D) * D;
    for (let i = 0; i < n; i++) {
      const r = Math.random(), title = this.titles[Math.floor(Math.random() ** 1.5 * this.titles.length)];
      const at = r < 0.72 ? now : r < 0.8 ? now - 3 * H : r < 0.88 ? today - D + 15 * H + 20 * MIN : r < 0.92 ? today - 5 * D + 9 * H : r < 0.95 ? now + 30_000 : r < 0.98 ? now - 58 * MIN : now - 59 * MIN + 30_000;
      const k = `${title} ${at}`, lot = lots.get(k);
      if (lot) lot.n++; else lots.set(k, { title, at, n: 1 });
    }
    return [...lots.values()];
  }

  // ── looking ──
  private static sheets(now: number) {
    const today = Math.floor(now / D) * D;
    return [["hour", `${new Date(now - 3 * H).toISOString().slice(0, 13)}Z`], ["day", iso(today - D).slice(0, 10)], ["day", iso(today - 5 * D).slice(0, 10)], ["month", new Date(Date.UTC(new Date(now).getUTCFullYear(), new Date(now).getUTCMonth(), 0)).toISOString().slice(0, 7)]] as [string, string][];
  }
  private own = (rows: any[]) => new Map<string, number>(rows.filter((t) => t.titleId.startsWith(this.prefix)).map((t) => [t.titleId, t.loans]));
  private order(what: string, body: any) {
    const [s, c, u] = [body.serverTime, body.computedAt, body.countedUpTo].map((t) => Date.parse(t));
    const right = s - c > 10_000 ? "stopped" : s - u <= 10_000 ? "live" : "catching-up";
    if (!what.startsWith("sheet ") && body.state !== right) /* a sheet's state goes by the list's times: contracts/redis.md */ this.complain(`${what}: says ${body.state}, its times say ${right}`);
    if (u > c) this.complain(`${what}: counted up to ${body.countedUpTo}, later than computed ${body.computedAt}`);
    if (c > s + 50) this.complain(`${what}: computed ${body.computedAt} after the answer's own time ${body.serverTime}`);
    const before = this.seen.get(what), now = { revision: body.revision, upTo: u };
    // Known (QA.md, m1): the sheet's own time first, then the list's older one, of the same revision.
    if (before && what.startsWith("sheet ") && now.revision === before.revision && now.upTo < before.upTo) this.note(this.odd, `(m1: a sheet's countedUpTo went back by ${before.upTo - now.upTo} ms at the same revision)`);
    else if (before && (now.revision < before.revision || now.upTo < before.upTo)) this.complain(`${what}: went back from ${before.revision}/${iso(before.upTo)} to ${now.revision}/${iso(now.upTo)}`);
    this.seen.set(what, now);
    return u;
  }
  private async look(path: string, take: (b: any, a: Reply) => void) {
    const a = await ask("GET", path, { ms: 9000 });
    this.slowest.board = Math.max(this.slowest.board, a.got - a.sent);
    if (a.status !== 200) this.note(this.odd, `${path.replace(/\?.*/, "").split("/").slice(0, 4).join("/").replace(this.prefix, "")} ${a.status} ${a.body?.code ?? a.text.slice(0, 50)}`);
    else take(a.body, a);
    return a;
  }
  lookAtBoard = (w: string) => this.look(`/v1/board/${w}?limit=1000`, (b, a) => {
    const upTo = this.order(w, b);
    const s = span(w, Date.parse(b.computedAt));
    if ((b.start && Date.parse(b.start)) !== (Number.isFinite(s[0]) ? s[0] : null)) this.complain(`${w}: start ${b.start}, computed at ${b.computedAt}`);
    if (b.incomplete) this.complain(`${w}: incomplete`);
    let last: any;
    for (const t of b.titles) { if (last && (t.loans > last.loans || (t.loans === last.loans && Buffer.compare(Buffer.from(t.titleId), Buffer.from(last.titleId)) <= 0))) this.complain(`${w}: order at rank ${t.rank}`); last = t; }
    this.claims.push({ what: w, got: a.got, upTo, span: s, counts: this.own(b.titles), floor: b.titles.length >= 1000 ? b.titles.at(-1).loans : 0, revision: b.revision, total: b.loans, base: w === "ever" ? w : undefined });
  });
  lookAtSheet = (kind: string, id: string) => this.look(`/v1/sheets/${kind}/${id}?limit=1000`, (b, a) => {
    const upTo = this.order(`sheet ${id}`, b);
    if (b.status === "incomplete") this.complain(`sheet ${id}: incomplete`);
    this.claims.push({ what: `sheet ${id}`, got: a.got, upTo, span: [Date.parse(b.start), Date.parse(b.end)], counts: this.own(b.titles), floor: b.titles.length >= 1000 ? b.titles.at(-1).loans : 0, revision: b.revision, total: b.loans, later: b.cameInLater, base: `sheet ${id}` });
  });
  lookAtList = () => this.look("/v1/sheets", (b, a) => {
    const upTo = this.order("sheets", b);
    for (const s of b.sheets) {
      if (s.status === "incomplete") this.complain(`list: ${s.id} incomplete`);
      this.claims.push({ what: `list ${s.id}`, got: a.got, upTo, span: [Date.parse(s.start), Date.parse(s.end)], counts: new Map(), floor: Infinity, revision: b.revision, total: s.loans, later: s.cameInLater, base: `sheet ${s.id}` });
    }
  });
  lookAtTitle = (id: string) => this.look(`/v1/titles/${id}`, (b, a) => {
    const upTo = Date.parse(b.countedUpTo);
    for (const w of b.windows) if (w.loans !== null) this.claims.push({ what: `title in ${w.window}`, got: a.got, upTo, span: [w.start ? Date.parse(w.start) : -Infinity, w.end ? Date.parse(w.end) : Infinity], counts: new Map([[id, w.loans]]), floor: Infinity, revision: 0 });
    for (const d of b.days) if (d.loans !== null) this.claims.push({ what: `title on ${d.id}`, got: a.got, upTo, span: [Date.parse(`${d.id}T00:00:00Z`), Date.parse(`${d.id}T00:00:00Z`) + D], counts: new Map([[id, d.loans]]), floor: Infinity, revision: 0 });
  });
  private loop(every: number, fn: () => Promise<unknown>) {
    this.loops.push((async () => { while (this.on) { const at = Date.now(); await fn(); await sleep(Math.max(10, at + every - Date.now())); } })());
  }
  /** Straight into a shard: its marks and its counts in one statement. */
  private shard(n: number) {
    const sql = `SELECT json_build_object('p', (SELECT json_agg(json_build_array(partition, counted_up_to)) FROM positions), 'e', (SELECT coalesce(json_object_agg(title_id, loans), '{}') FROM loans_ever WHERE starts_with(title_id, '${this.prefix}')));\n`;
    this.loops.push((async () => {
      while (this.on) {
        const psql = spawn("docker", ["exec", "-i", "showcase-top-k-postgres-1", "psql", "-U", "postgres", "-d", `loans_${n}`, "-XqAt"], { stdio: ["pipe", "pipe", "ignore"] });
        this.children.push(psql);
        let rest = "", over = false, answered = true;
        psql.on("error", () => (over = true)).on("exit", () => (over = true));
        psql.stdin.on("error", () => {});
        psql.stdout.on("data", (d) => {
          rest += d;
          for (let i; (i = rest.indexOf("\n")) >= 0; rest = rest.slice(i + 1)) {
            answered = true;
            const got = Date.now(), row = JSON.parse(rest.slice(0, i));
            for (const [p, mark] of row.p ?? []) if (mark) this.claims.push({ what: `shard ${n} (partition ${p})`, got, upTo: Date.parse(mark), span: [-Infinity, Infinity], counts: new Map(Object.entries(row.e)), floor: Infinity, revision: -1 - n });
          }
        });
        while (this.on && !over) { if (answered) { answered = false; psql.stdin.write(sql); } await sleep(400); }
        psql.stdin.end();
        await sleep(700);
      }
    })());
  }
  async begin() {
    await this.bases();
    WINDOWS.forEach((w) => this.loop(400, () => this.lookAtBoard(w)));
    let i = 0;
    this.loop(400, () => { const all = Books.sheets(Date.now()); return this.lookAtSheet(...all[i++ % all.length]); });
    this.loop(900, this.lookAtList);
    this.loop(700, () => this.lookAtTitle(this.titles[i % this.titles.length]));
    for (const n of [0, 1, 2, 3]) this.shard(n);
  }
  private async bases() {
    const all = await ask("GET", "/v1/sheets");
    for (const s of all.body.sheets) this.base.set(`sheet ${s.id}`, { loans: s.loans, later: s.cameInLater });
    this.base.set("ever", { loans: (await ask("GET", "/v1/board/ever?limit=1")).body.loans, later: 0 });
  }
  async stop() { this.on = false; await Promise.race([Promise.all(this.loops), sleep(12_000)]); for (const c of this.children) c.stdin?.end(); }

  // ── judging ──
  private right(s: Span, which: (h: Handed) => boolean) {
    const counts = new Map<string, number>();
    for (const h of this.handed) if (which(h)) for (const l of h.lots) if (l.at >= s[0] && l.at < s[1]) counts.set(l.title, (counts.get(l.title) ?? 0) + l.n);
    return counts;
  }
  private static sum = (m: Map<string, number>) => [...m.values()].reduce((a, b) => a + b, 0);
  /** Every claim against the books; returns how many were looked at. */
  judge(): number {
    const shardTitles = new Map<number, Set<string>>();
    for (const c of this.claims) if (c.revision < 0) for (const t of c.counts.keys()) (shardTitles.get(c.revision) ?? shardTitles.set(c.revision, new Set()).get(c.revision)!).add(t);
    // Of each span the claims in the order of time, and the requests that had been answered, or sent, by then added as it goes.
    const running = (span: Span, order: Handed[], when: (h: Handed) => number, until: number, at: { i: number; counts: Map<string, number> }) => {
      for (; at.i < order.length && when(order[at.i]) < until; at.i++) for (const l of order[at.i].lots) if (l.at >= span[0] && l.at < span[1]) at.counts.set(l.title, (at.counts.get(l.title) ?? 0) + l.n);
      return at.counts;
    };
    const answered = this.handed.filter((h) => h.accepted !== undefined).sort((a, b) => a.accepted! - b.accepted!), sent = [...this.handed].sort((a, b) => a.sent - b.sent);
    for (const group of Object.values(Object.groupBy(this.claims, (c) => String(c.span)))) {
      const [lower, upper] = [{ i: 0, counts: new Map<string, number>() }, { i: 0, counts: new Map<string, number>() }], least = new Map<Claim, Map<string, number>>();
      for (const c of group!.sort((a, b) => a.upTo - b.upTo)) least.set(c, new Map(running(c.span, answered, (h) => h.accepted!, c.upTo, lower)));
      for (const c of group!.sort((a, b) => a.got - b.got)) this.hold(c, least.get(c)!, running(c.span, sent, (h) => h.sent, c.got + 1, upper), c.revision < 0 ? shardTitles.get(c.revision) ?? new Set() : null);
    }
    return this.claims.length;
  }
  private hold(c: Claim, least: Map<string, number>, most: Map<string, number>, expected: Set<string> | null) {
      const where = `${c.what}, revision ${c.revision}, counted up to ${iso(c.upTo)}, seen ${iso(c.got)}`;
      for (const [t, n] of c.counts) {
        if (n < (least.get(t) ?? 0)) this.complain(`CLAIMS TOO MUCH: ${where}: ${t} ${n}, but ${least.get(t)} were answered before`);
        if (n > (most.get(t) ?? 0)) this.complain(`TOO MANY: ${where}: ${t} ${n}, and only ${most.get(t) ?? 0} were ever sent`);
      }
      for (const [t, n] of least) if (!c.counts.has(t) && (expected ? expected.has(t) : n > c.floor)) this.complain(`CLAIMS TOO MUCH: ${where}: ${t} isn't there, and ${n} were answered before`);
      const base = c.base && this.base.get(c.base);
      if (base && c.total !== undefined) {
        const [lo, hi, more] = [Books.sum(least), Books.sum(most), c.total - base.loans];
        if (more < lo || more > hi) this.complain(`TOTAL: ${where}: grew by ${more}, and it must be ${lo} to ${hi}`);
        if (c.later !== undefined && c.span[1] <= this.handed[0]?.sent) { const l = c.later - base.later; if (l !== more) this.complain(`CAME IN LATER: ${where}: ${l}, and the sheet grew by ${more}`); }
      }
  }
  /** Would it be noticed? How many complaints there are if every countedUpTo claimed so many ms more. */
  ifItClaimed(more: number): number {
    const real = [...this.wrong];
    for (const c of this.claims) c.upTo += more;
    this.wrong.length = 0; this.judge();
    const found = this.wrong.length;
    for (const c of this.claims) c.upTo -= more;
    this.wrong.length = 0; this.wrong.push(...real);
    return found;
  }
  /** Until the boards say that everything is counted; then, once, whether it is exactly what was handed in. */
  async exact(limit: number): Promise<number> {
    const last = Math.max(...this.handed.map((h) => h.accepted ?? Infinity)), from = Date.now();
    if (!Number.isFinite(last)) { this.complain("not everything has a 202"); return NaN; }
    const wanted = [...WINDOWS, "sheets"]; let done = 0;
    for (const w of wanted) {
      for (;;) {
        const c = this.claims.find((c) => (w === "sheets" ? c.what.startsWith("sheet ") : c.what === w) && c.upTo > last);
        if (c) {
          done = Math.max(done, c.got);
          const right = this.right(c.span, () => true);
          for (const [t, n] of right) if (c.counts.get(t) !== n && (c.counts.has(t) || n > c.floor)) this.complain(`NOT EXACT: ${w} revision ${c.revision}: ${t} has ${c.counts.get(t)}, handed in ${n}`);
          for (const [t, n] of c.counts) if (!right.has(t)) this.complain(`NOT EXACT: ${w}: ${t} has ${n}, handed in 0 in this window`);
          break;
        }
        if (Date.now() > from + limit * 1000) { this.complain(`NOT COUNTED within ${limit} s: ${w}`); break; }
        await sleep(100);
      }
    }
    return (done - from) / 1000;
  }
  ever = () => this.right([-Infinity, Infinity], () => true);
  get loans() { return this.handed.reduce((n, h) => n + h.lots.reduce((m, l) => m + l.n, 0), 0); }
}
