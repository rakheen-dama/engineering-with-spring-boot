// Dueslip without Dueslip: the gateway's page and API, in memory. For building the page and its browser tests; nothing in
// src/ imports this, so it is never in the bundle. Follows ../contracts; contract.ts checks every request and answer.
import { createHash, randomBytes } from "node:crypto";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import path from "node:path";
import type { Board, Comparison, Counting, Desks, Gap, Kind, Row, SetAside, Sheet, SheetHead, Sheets, State, Status, Title, Window } from "../src/logic/types.ts";
import { WINDOWS } from "../src/logic/types.ts";
import { operation } from "./contract.ts";

const DIST = path.resolve(import.meta.dirname, "../dist");
/** The built page, read once: a build that runs meanwhile empties the folder. */
const built = new Map<string, Buffer>(existsSync(DIST) ? (readdirSync(DIST, { recursive: true }) as string[]).filter((f) => statSync(path.join(DIST, f)).isFile()).map((f) => [f.replaceAll(path.sep, "/"), readFileSync(path.join(DIST, f))]) : []);
const TYPES: Record<string, string> = { ".html": "text/html; charset=utf-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };

const ZONE = "Europe/London";
const [MINUTE, HOUR, DAY] = [60_000, 3_600_000, 86_400_000];
const iso = (ms: number) => new Date(ms).toISOString();
const local = (ms: number) => {
  const p = Object.fromEntries(new Intl.DateTimeFormat("en-GB", { timeZone: ZONE, year: "numeric", month: "numeric", day: "numeric", hour: "numeric", hourCycle: "h23", minute: "numeric", second: "numeric" }).formatToParts(ms).map((x) => [x.type, Number(x.value)]));
  return { y: p.year, m: p.month, d: p.day, offset: Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second) - Math.floor(ms / 1000) * 1000 };
};
/** The first moment of a day there. London's clocks never change at midnight. */
const dayStart = (y: number, m: number, d: number) => {
  const utc = Date.UTC(y, m - 1, d);
  return utc - local(utc).offset;
};
const dateOf = (ms: number) => {
  const { y, m, d } = local(ms);
  return `${y}-${String(m).padStart(2, "0")}-${String(d).padStart(2, "0")}`;
};

// 600 titles that nobody wrote.
const A = ["Salt", "Quiet", "Paper", "Winter", "Copper", "Hollow", "Amber", "Northern", "Borrowed", "Glass", "Second", "Drowned", "Patient", "Crooked", "Silver", "Forgotten", "Burning", "Narrow", "Wild", "Last"];
const B = ["Orchard", "Lantern", "Harbour", "Bridge", "Garden", "Clock", "River", "Letter", "Island", "Staircase", "Station", "Map", "Winter", "Kitchen", "Window", "Ferry", "Field", "Archive", "Tide", "Shelf"];
const C = [(a: string, b: string) => `The ${a} ${b}`, (a: string, b: string) => `A ${b} for ${a === "Last" ? "Later" : `the ${a}`}`, (a: string, b: string) => `${a} ${b}s`, (a: string, b: string) => `What the ${b} Kept, and Other ${a} Stories from the Coast`];
const FIRST = ["Ines", "Tobias", "Oona", "Marek", "Leonie", "Idris", "Petra", "Callum", "Yara", "Edmund", "Sunniva", "Joao"];
const LAST = ["Marlowe", "Renn", "Feld", "Okafor", "Vance", "Hallam", "Quist", "Ashdown", "Moreau", "Pell", "Lindqvist", "Tarrant"];
export const TITLES = Array.from({ length: 600 }, (_, i) => {
  const n = (i * 7 + 3) % 400;
  return { titleId: `hw-${String(i + 1).padStart(4, "0")}`, title: C[Math.floor(i / 400) + 2 * Number(i % 9 === 0)](A[n % 20], B[Math.floor(n / 20)]), author: `${FIRST[(i * 5) % 12]} ${LAST[(i * 7 + Math.floor(i / 12)) % 12]}` };
});
const CATALOGUE = new Map(TITLES.map((t) => [t.titleId, t]));
const OPENING = readFileSync(path.resolve(import.meta.dirname, "../../contracts/data/opening.csv"), "utf8").trim().split(/\r?\n/).slice(1).map((l) => l.split(",")).map(([id, n]) => [id, Number(n)] as const);

const TEXTS: Record<string, string> = {
  "invalid-request": "Something in the request is not right.", "not-found": "There is nothing here.", "comparison-running": "The books are being compared already.", unexpected: "Something went wrong on our side.",
  "upstream-unavailable": "A part of Dueslip can't be reached.", "upstream-timeout": "A part of Dueslip took too long.", busy: "Too much at once. Try again shortly.", "figures-unavailable": "There are no figures to show right now.", "books-unavailable": "The desks' books aren't answering.",
};
class Refused extends Error {
  readonly status: number;
  readonly code: string;
  constructor(status: number, code: string) {
    super(TEXTS[code]);
    this.status = status;
    this.code = code;
  }
}
export interface ApiCall { method: string; path: string; query: string; status: number; body: unknown; at: number }
type Instead = { status: number; code: string } | "lost" | "silence" | undefined;

/** The most lent first; equal counts in the order of their ids. */
const ranked = (loans: Map<string, number>): Row[] => [...loans].filter(([, n]) => n > 0).sort(([a, n], [b, m]) => m - n || (a < b ? -1 : 1)).slice(0, 1000)
  .map(([titleId, n], i) => ({ rank: i + 1, titleId, title: CATALOGUE.get(titleId)?.title ?? null, author: CATALOGUE.get(titleId)?.author ?? null, loans: n }));
const sum = (loans: Map<string, number>) => [...loans.values()].reduce((a, b) => a + b, 0);

export class Mock {
  /** What is lent, by window. `lend` adds to all; a test may write into one. */
  loans: Record<Window, Map<string, number>> = { "last-60-minutes": new Map(), today: new Map(), "this-month": new Map(), ever: new Map(OPENING) };
  sheets = new Map<string, { head: SheetHead; loans: Map<string, number> }>();
  meta = { demo: true, countingRoom: true };
  /** Of every 2 s. Off: a publication goes out when a test says `publish()`. */
  publishing = true;
  incomplete = false;
  waiting = 40;
  revision = 184_000;
  /** Behind by this much (ms). */
  behind = 1200;
  facts: Board["facts"] = [];
  counting: Pick<Counting, "repeats"> & { setAside: SetAside[]; gaps: Gap[] } = { repeats: { requests: 0, lastMinute: 0 }, setAside: [], gaps: [] };
  desks: Desks = { ready: true, lending: { loansPerSecond: 0 }, loans: { lent: 30_000, handedIn: 30_000, toHandIn: 0 }, requests: { waiting: 0, repeated: 0 }, van: { outOfReach: false, loansOnBoard: 0 }, line: { cut: false }, answersToLose: 0, comparison: null, serverTime: iso(Date.now()) };
  /** How long a comparison takes, and what comes of it. */
  comparing = { ms: 1200, end: null as Partial<Comparison> | null };
  /** An answer instead of the mock's; "lost": it was done, and the connection breaks; "silence": nobody answers. */
  instead: ((asked: { method: string; path: string }) => Instead) | null = null;
  /** A call waits here before it is done. */
  before: ((asked: { method: string; path: string; body: unknown }) => Promise<void> | undefined) | null = null;
  /** A call waits here after it was done, before it is answered. */
  hold: ((asked: { method: string; path: string }) => Promise<void> | undefined) | null = null;

  calls: ApiCall[] = [];
  /** Whatever didn't keep to the contract. The tests want this empty. */
  violations: string[] = [];
  origin = "";
  private published = { at: Date.now(), upTo: Date.now(), boards: {} as Record<Window, Row[]>, sums: {} as Record<Window, number> };
  private server: Server | null = null;
  private clock: ReturnType<typeof setInterval>[] = [];
  private seed = 7;

  constructor() {
    this.closed();
    this.publish();
  }

  async start(port = 0) {
    this.server = createServer((req, res) => void this.answer(req, res).catch((e) => {
      this.violations.push(String(e?.stack ?? e));
      res.destroy();
    }));
    await new Promise<void>((resolve, reject) => this.server!.once("error", reject).listen(port, "127.0.0.1", resolve));
    this.origin = `http://127.0.0.1:${(this.server.address() as AddressInfo).port}`;
    this.clock = [setInterval(() => this.publishing && this.publish(), 2000), setInterval(() => this.lendASecond(), 1000)];
    return this;
  }
  async stop() {
    this.clock.forEach(clearInterval);
    this.server?.closeAllConnections();
    await new Promise((r) => this.server?.close(r));
  }

  // ── For the tests ──

  random = () => {
    this.seed = (Math.imul(this.seed, 1664525) + 1013904223) >>> 0;
    return this.seed / 2 ** 32;
  };
  of = (method: string, path: string | RegExp) => this.calls.filter((c) => c.method === method && (typeof path === "string" ? c.path === path : path.test(c.path)));
  lend(titleId: string, n = 1) {
    for (const w of WINDOWS) this.loans[w].set(titleId, (this.loans[w].get(titleId) ?? 0) + n);
  }
  /** Popular titles more often. */
  lendSome(n: number) {
    for (let i = 0; i < n; i++) this.lend(TITLES[Math.min(599, Math.floor(600 * this.random() ** 2.6))].titleId);
  }
  publish() {
    const now = Date.now();
    this.revision++;
    this.published = { at: now, upTo: now - this.behind, boards: Object.fromEntries(WINDOWS.map((w) => [w, ranked(this.loans[w])])) as Record<Window, Row[]>, sums: Object.fromEntries(WINDOWS.map((w) => [w, sum(this.loans[w])])) as Record<Window, number> };
  }
  /** Busy enough to look like an afternoon. */
  afternoon() {
    this.lendSome(1300);
    for (const [n, ...windows] of [[4100, "today", "this-month", "ever"], [60_000, "this-month", "ever"]] as [number, ...Window[]][]) for (let i = 0; i < n; i++) {
      const id = TITLES[Math.min(599, Math.floor(600 * this.random() ** 2.2))].titleId;
      for (const w of windows) this.loans[w].set(id, (this.loans[w].get(id) ?? 0) + 1);
    }
    this.counting.repeats = { requests: 17, lastMinute: 3 };
    this.publish();
    return this;
  }

  // ── What is over ──

  private closed() {
    const now = Date.now();
    const add = (kind: Kind, id: string, start: number, end: number, n: number, status: Status) => {
      const loans = new Map<string, number>();
      for (let i = 0; i < n; i++) {
        const t = TITLES[Math.min(599, Math.floor(600 * this.random() ** 2.4))].titleId;
        loans.set(t, (loans.get(t) ?? 0) + 1);
      }
      const openUntil = end + 7 * DAY;
      this.sheets.set(`${kind}/${id}`, { loans, head: { kind, id, start: iso(start), end: iso(end), openUntil: iso(openUntil), openUntilDay: dateOf(openUntil - 1), status, loans: n, cameInLater: Math.floor(n * 0.04), revision: this.revision } });
    };
    const hour = Math.floor(now / HOUR) * HOUR;
    for (let i = 1; i <= 24; i++) add("hour", `${iso(hour - i * HOUR).slice(0, 13)}Z`, hour - i * HOUR, hour - (i - 1) * HOUR, i === 9 ? 0 : 150 + Math.floor(this.random() * 500), "open");
    const { y, m, d } = local(now);
    for (let i = 1; i <= 8; i++) {
      const date = new Date(Date.UTC(y, m - 1, d - i));
      const next = new Date(Date.UTC(y, m - 1, d - i + 1));
      const start = dayStart(date.getUTCFullYear(), date.getUTCMonth() + 1, date.getUTCDate());
      add("day", dateOf(start), start, dayStart(next.getUTCFullYear(), next.getUTCMonth() + 1, next.getUTCDate()), 4200 + Math.floor(this.random() * 1500), i === 8 ? "final" : "open");
    }
    for (let i = 1; i <= 2; i++) {
      const date = new Date(Date.UTC(y, m - 1 - i, 1));
      const next = new Date(Date.UTC(y, m - i, 1));
      const start = dayStart(date.getUTCFullYear(), date.getUTCMonth() + 1, 1);
      add("month", dateOf(start).slice(0, 7), start, dayStart(next.getUTCFullYear(), next.getUTCMonth() + 1, 1), 30_000, i === 2 ? "incomplete" : now > dayStart(next.getUTCFullYear(), next.getUTCMonth() + 1, 1) + 7 * DAY ? "final" : "open");
    }
  }

  // ── The desks ──

  private lendASecond() {
    const { desks } = this;
    const n = desks.lending.loansPerSecond;
    const van = desks.van.outOfReach ? Math.round(n / 41) : 0;
    const stuck = desks.line.cut ? n : van;
    desks.loans.lent += n;
    desks.loans.toHandIn += stuck;
    desks.van.loansOnBoard += van;
    if (n > 0 && desks.line.cut) desks.requests.waiting = Math.min(41, desks.requests.waiting + 9);
    this.handIn(n - stuck);
    if (!desks.line.cut) {
      desks.requests.waiting = 0;
      if (desks.answersToLose > 0) {
        desks.answersToLose--;
        desks.requests.repeated++;
        this.counting.repeats = { requests: this.counting.repeats.requests + 1, lastMinute: this.counting.repeats.lastMinute + 1 };
      }
      const back = desks.loans.toHandIn - (desks.van.outOfReach ? desks.van.loansOnBoard : 0);
      if (!desks.van.outOfReach) desks.van.loansOnBoard = 0;
      desks.loans.toHandIn -= back;
      this.handIn(back);
    }
  }
  private handIn(n: number) {
    if (n <= 0) return;
    this.desks.loans.handedIn += n;
    this.lendSome(n);
  }
  private standing = (): Desks => ({ ...structuredClone(this.desks), serverTime: iso(Date.now()) });

  private compare() {
    const before = this.desks.comparison;
    if (before?.status === "running") throw new Refused(409, "comparison-running");
    const running: Comparison = { id: (before?.id ?? 0) + 1, status: "running", reason: null, startedAt: iso(Date.now()), finishedAt: null, countedUpTo: null, toHandIn: this.desks.loans.toHandIn, windows: [] };
    this.desks.comparison = running;
    setTimeout(() => {
      const window = (w: Window) => {
        const n = sum(this.loans[w]);
        return { window: w, titlesCompared: 600, titlesNotListed: 0, handedIn: n, counted: n, differ: 0, differing: [] };
      };
      this.desks.comparison = { ...running, status: "done", finishedAt: iso(Date.now()), countedUpTo: iso(this.published.upTo), windows: [window("ever"), window("today"), window("this-month")], ...this.comparing.end };
    }, this.comparing.ms);
  }

  // ── The answers ──

  private fresh() {
    const now = Date.now();
    const state: State = now - this.published.at > 10_000 ? "stopped" : now - this.published.upTo <= 10_000 ? "live" : "catching-up";
    return { zone: ZONE, computedAt: iso(this.published.at), countedUpTo: iso(this.published.upTo), serverTime: iso(now), state };
  }
  private span(w: Window) {
    const now = this.published.at;
    const { y, m, d } = local(now);
    const next = new Date(Date.UTC(y, m - 1, d + 1));
    if (w === "ever") return { start: null, end: null };
    if (w === "last-60-minutes") return { start: iso((Math.floor(now / MINUTE) - 59) * MINUTE), end: iso((Math.floor(now / MINUTE) + 1) * MINUTE) };
    if (w === "today") return { start: iso(dayStart(y, m, d)), end: iso(dayStart(next.getUTCFullYear(), next.getUTCMonth() + 1, next.getUTCDate())) };
    return { start: iso(dayStart(y, m, 1)), end: iso(m === 12 ? dayStart(y + 1, 1, 1) : dayStart(y, m + 1, 1)) };
  }
  private board(w: Window, limit: number): Board {
    const { boards, sums, at } = this.published;
    const rows = boards[w];
    const facts = [
      ...(rows.length ? [{ key: "merged", text: `Merged from 4 shards: ${rows.length < 10 ? `${rows.length} + 0 + 0 + 0` : "3 + 1 + 4 + 2"} of the first ${Math.min(10, rows.length)} titles` }] : []),
      ...this.facts, { key: "computed-once", text: `Computed once for everyone, ${((Date.now() - at) / 1000).toFixed(1)} s ago; this answer was one Redis read` },
    ];
    return { window: w, ...this.span(w), revision: this.revision, ...this.fresh(), loans: sums[w], incomplete: this.incomplete, waiting: this.waiting, titles: rows.slice(0, limit), facts };
  }
  private title(titleId: string): Title {
    const standing = (rows: Row[]) => {
      const row = rows.find((r) => r.titleId === titleId);
      return { rank: row?.rank ?? null, loans: row ? row.loans : rows.length < 1000 ? 0 : null };
    };
    const { zone, countedUpTo, serverTime, state } = this.fresh();
    return {
      titleId, title: CATALOGUE.get(titleId)?.title ?? null, author: CATALOGUE.get(titleId)?.author ?? null, zone, countedUpTo, serverTime, state,
      windows: WINDOWS.map((window) => ({ window, ...this.span(window), ...standing(this.published.boards[window]) })),
      days: [...this.sheets.values()].filter((s) => s.head.kind === "day").slice(0, 7).map((s) => ({ id: s.head.id, status: s.head.status, ...standing(ranked(s.loans)) })),
    };
  }
  private counts(): Counting {
    const fresh = this.fresh();
    const { setAside, gaps, repeats } = this.counting;
    return { ...fresh, revision: this.revision, repeats, setAside: { count: setAside.length, latest: setAside }, gaps: { count: gaps.length, latest: gaps }, partitions: [0, 1, 2, 3].map((n) => ({ partition: n, shard: n, position: 81_000 + n, end: 81_000 + n + this.waiting / 4, waiting: Math.round(this.waiting / 4), countedUpTo: iso(this.published.upTo + n * 120), loansPerSecond: this.desks.lending.loansPerSecond / 4 + n * 1.5, rowsPerSecond: 26.5 + n, held: false })) };
  }

  private route(method: string, url: URL, body: any): [number, unknown] | string {
    const [, area, what, kind, id, file] = url.pathname.split("/");
    const limit = Number(url.searchParams.get("limit") ?? 100);
    if (url.pathname === "/api/meta") return [200, { app: "top-k", name: "Dueslip", environment: "local", jaegerUrl: "http://localhost:31130", lessonUrl: "https://example.org/system-designs/top-k", apiDocs: "/swagger-ui/index.html", ...this.meta }];
    if (area === "v1" && what === "board") return [200, this.board(kind as Window, limit)];
    if (area === "v1" && what === "titles") return [200, this.title(kind)];
    if (area === "v1" && what === "sheets") {
      if (!kind) return [200, { ...this.fresh(), revision: this.revision, sheets: [...this.sheets.values()].map((s) => s.head) } satisfies Sheets];
      const sheet = this.sheets.get(`${kind}/${id}`);
      if (!sheet) throw new Refused(404, "not-found");
      const titles = ranked(sheet.loans);
      if (file) return `rank,titleId,title,author,loans\r\n${titles.map((t) => `${t.rank},${t.titleId},"${t.title ?? ""}",${t.author ?? ""},${t.loans}\r\n`).join("")}`;
      return [200, { ...sheet.head, ...this.fresh(), titles: titles.slice(0, limit) } satisfies Sheet];
    }
    if (url.pathname === "/api/counting" && this.meta.countingRoom) return [200, this.counts()];
    if (area === "api" && what === "demo" && this.meta.demo) {
      const { desks } = this;
      if (kind === "lending") desks.lending = { loansPerSecond: body.loansPerSecond };
      if (kind === "van") desks.van.outOfReach = body.outOfReach;
      if (kind === "line") desks.line.cut = body.cut;
      if (kind === "lost-answers") desks.answersToLose = Math.min(100, desks.answersToLose + body.count);
      if (kind === "comparison") this.compare();
      return [method === "POST" && kind === "comparison" ? 202 : 200, this.standing()];
    }
    throw new Refused(404, "not-found");
  }

  private policy(page: string) {
    const scripts = [...page.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(([, s]) => ` 'sha256-${createHash("sha256").update(s).digest("base64")}'`).join("");
    return `default-src 'self'; script-src 'self'${scripts}; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`;
  }

  private async answer(req: IncomingMessage, res: ServerResponse) {
    const method = req.method!;
    const raw = req.url!.split("?")[0];
    const url = new URL(req.url!, "http://mock");
    if (!/^\/(v1|api)(\/|$)/.test(raw)) {
      const file = built.get(raw.slice(1));
      const page = built.get("index.html")!;
      res.writeHead(200, { "Content-Type": TYPES[file ? path.extname(raw) : ".html"] ?? "application/octet-stream", "Content-Security-Policy": this.policy(page.toString()), "X-Content-Type-Options": "nosniff" });
      return void res.end(file ?? page);
    }
    const chunks: Buffer[] = [];
    for await (const c of req) chunks.push(c as Buffer);
    const sent = Buffer.concat(chunks).toString();
    const body = sent ? JSON.parse(sent) : undefined;
    const op = operation(method, raw);
    if (/%|\/\/|;/.test(raw)) this.violations.push(`not a plain path: ${raw}`);
    if (!op) this.violations.push(`not in the contract: ${method} ${raw}`);
    const wrong = op?.requestWrong(body, url.searchParams);
    if (wrong) this.violations.push(`${method} ${raw}: ${wrong}`);

    const call: ApiCall = { method, path: raw, query: url.search, status: 0, body, at: Date.now() };
    this.calls.push(call);
    let status: number;
    let json: unknown;
    const instead = this.instead?.({ method, path: raw });
    if (instead === "silence") return;
    await this.before?.({ method, path: raw, body });
    try {
      if (instead && instead !== "lost") throw new Refused(instead.status, instead.code);
      const answer = this.route(method, url, body);
      if (typeof answer === "string") {
        call.status = 200;
        res.writeHead(200, { "Content-Type": "text/csv;charset=UTF-8", "Content-Disposition": `attachment; filename="dueslip-${raw.split("/").slice(3, 5).join("-")}-open.csv"` });
        return void res.end(answer);
      }
      [status, json] = answer;
    } catch (e) {
      if (!(e instanceof Refused)) throw e;
      status = e.status;
      json = { type: "about:blank", title: "Refused", status, detail: e.message, code: e.code };
    }
    if (instead === "lost") {
      // After a few bytes: Chrome itself repeats a request whose connection closed without any.
      res.writeHead(200, { "Content-Type": "application/json", "Content-Length": "1000" }).write("{");
      return void setTimeout(() => res.destroy(), 20);
    }
    const off = op?.answerWrong(status, json);
    if (off) this.violations.push(`the mock's ${status} to ${method} ${raw}: ${off}`);
    call.status = status;
    await this.hold?.({ method, path: raw });
    res.writeHead(status, { "Content-Type": status < 400 ? "application/json" : "application/problem+json", "Cache-Control": "no-store", "X-Trace-Id": randomBytes(16).toString("hex"), ...(status === 503 ? { "Retry-After": "1" } : {}) });
    res.end(JSON.stringify(json));
  }
}
