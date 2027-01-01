// A small Dueslip after contracts/, all in memory: so that the journeys can be tried without the app, and be shown to fail when one thing is
// broken. Not the app, and no model for it.
//   node checks/fake/app.ts <port> [what is broken, by commas]      QA_UI=<a folder with the built page, instead of the fake's own>
import { createHash, randomUUID } from "node:crypto";
import { existsSync, readFileSync, statSync } from "node:fs";
import { createServer } from "node:http";
import { extname, join, normalize } from "node:path";
import { passOf } from "../../support/desk.ts";
import { PROJECT, ZONE } from "../../support/env.ts";
import { SERVICES } from "../../support/infra.ts";
import { shardOf } from "../../support/shards.ts";
import { DAY, daySheet, floor, HOUR, hourAndMinute, MINUTE, openUntilDay, sheetsAt, stateOf, WINDOWS, windowAt, type Window } from "../../support/times.ts";
import { inOrder, type Counted } from "../../support/truth.ts";

const port = Number(process.argv[2]);
const breaks = new Set((process.argv[3] ?? "").split(",").filter(Boolean));
const broken = (what: string) => breaks.has(what);
const iso = (at: number) => new Date(at).toISOString();
const sleep = (ms: number) => new Promise<void>((ok) => setTimeout(ok, ms));
type Counts = Map<string, number>;
const bump = <K>(counts: Map<K, number>, key: K, by = 1) => void counts.set(key, (counts.get(key) ?? 0) + by);

// ── Containers ──
interface Box { running: boolean; paused: boolean; since: number; restarts: number; died: number }
const boxes = new Map<string, Box>(SERVICES.map((s) => [s, { running: true, paused: false, since: Date.now() - 60_000, restarts: 0, died: 0 }]));
const seconds = (service: string) => ({ "loan-ingest": 3, "loan-counter": broken("slow-recovery") ? 64 : 4, "top-titles": 3, desks: 2, postgres: 2, kafka: 6, redis: 1 })[service] ?? 0;
/** It runs, and has had the time it needs after a start. */
const up = (service: string) => {
  const box = boxes.get(service)!;
  return box.running && !box.paused && Date.now() - box.since >= seconds(service) * 1000;
};
const closed = new Set<number>();
/** loan-counter counts: after a SIGKILL its partitions are free only 10 s later. */
const counting = () => up("loan-counter") && Date.now() - boxes.get("loan-counter")!.died >= 10_000 && up("kafka") && up("postgres") && !stuck;
let stuck = false;

// ── Kafka: the loans, and the last publication ──
interface Loan { titleId: string; at: number }
interface Rec extends Loan { got: number; key: string; copy: string; first: boolean }
const log: Rec[][] = [[], [], [], []];
/** A journey has handed something in: whatever is slow is so from here on. */
let begun = false;
const append = (loans: Loan[], key: string, copy = randomUUID() as string) => {
  const got = Date.now();
  begun ||= loans.some((l) => l.titleId.startsWith("qa-"));
  loans.forEach((l, i) => log[partitionOf(l.titleId)].push({ ...l, got, key, copy, first: i === 0 }));
};
const partitionOf = (titleId: string) => (broken("one-shard") ? 0 : shardOf(titleId));

// ── loan-ingest ──
let ingestStarts = 0;
let halves = 0;
let ingestDied = 0;
interface Said { status: number; code?: string; acceptedAt?: number; refused?: number[] }
async function accept(desk: string, key: string, loans: Loan[]): Promise<Said> {
  const print = createHash("sha256").update(JSON.stringify(loans)).digest("hex").slice(0, 32);
  let full = [broken("key-without-desk") ? "" : desk, broken("loans-only") ? "" : key, broken("key-only") ? "" : print].join(":");
  if (broken("counts-repeats") || (broken("lost-twice") && /^(desk|van)-/.test(desk))) full += randomUUID();
  if (boxes.get("loan-ingest")!.paused) return sleep(5000).then(() => ({ status: 504, code: "upstream-timeout" }));
  if (!up("loan-ingest")) {
    if (broken("half-counts") && halves++ < 5) append(loans, randomUUID()); // half sent, and its key is lost with it
    return { status: 502, code: "upstream-unavailable" };
  }
  if (!up("kafka")) {
    await sleep(broken("slow-503") ? 7000 : 1500);
    if (broken("own-twice") && desk === "qa-1") append(loans, randomUUID());
    return { status: 503, code: broken("busy-instead") ? "busy" : "not-recorded" };
  }
  if ((broken("needs-counter") && !up("loan-counter")) || (broken("needs-shards") && closed.size)) return { status: 503, code: "not-recorded" };
  const mine = ingestStarts;
  await sleep(broken("slow-ingest") ? 250 : 10);
  if (mine !== ingestStarts || !up("loan-ingest")) return { status: 502, code: "upstream-unavailable" };
  if (broken("ingest-forgets") && ingestStarts && Date.now() - boxes.get("loan-ingest")!.since < 6000) return { status: 202, acceptedAt: Date.now() };
  append(loans, full);
  return { status: 202, acceptedAt: Date.now() };
}
function judge(raw: { titleId: string; loanedAt: string }[]): { loans: Loan[]; said?: Said } {
  const now = Date.now();
  const loans = raw.map((l) => ({ titleId: l.titleId, at: Date.parse(l.loanedAt) }));
  const old = (at: number) => now - at > 7 * DAY && !broken("takes-old");
  const ahead = (at: number) => at - now > 60_000 && !broken("takes-future");
  const refused = loans.flatMap((l, i) => (old(l.at) || ahead(l.at) ? [i] : []));
  if (!refused.length) return { loans };
  if (loans.some((l) => l.at < 0) && broken("year-zero-sticks")) stuck = true;
  if (broken("part-counted")) append(loans.filter((_, i) => !refused.includes(i)), randomUUID());
  return { loans, said: { status: 422, code: old(loans[refused[0]].at) ? "too-old" : "clock-ahead", refused } };
}

// ── loan-counter: four shards ──
interface Shard { ever: Counts; cells: Map<string, Counts>; totals: Map<string, number>; later: Map<string, number>; keys: Map<string, { copy: string; at: number }>; position: number; mark: number; repeats: number }
const shards: Shard[] = [0, 1, 2, 3].map(() => ({ ever: new Map(), cells: new Map(), totals: new Map(), later: new Map(), keys: new Map(), position: 0, mark: Date.now(), repeats: 0 }));
const spans = new Map<number, [string, number][]>();
/** hour, day and month of a loan, with their ends. */
const spansOf = (at: number) => {
  const hour = floor(at, HOUR);
  let found = spans.get(hour);
  if (!found) spans.set(hour, (found = [[`hour ${hour}`, hour + HOUR], [`day ${daySheet(hour).start}`, daySheet(hour).end], [`month ${windowAt("this-month", hour).start}`, windowAt("this-month", hour).end]]));
  return found;
};
function apply(shard: Shard, r: Loan & { got: number }, n = 1) {
  const at = broken("arrival-time") ? r.got : r.at;
  bump(shard.ever, r.titleId, n);
  bump(shard.totals, "ever", n);
  for (const [cell, end] of [[`minute ${floor(at, MINUTE)}`, Infinity] as [string, number], ...spansOf(at)]) {
    let counts = shard.cells.get(cell);
    if (!counts) shard.cells.set(cell, (counts = new Map()));
    bump(counts, r.titleId, n);
    bump(shard.totals, cell, n);
    if (r.got >= end && !broken("later-unsaid")) bump(shard.later, cell, n);
  }
}
let lost = 0;
const lateDoubles: { due: number; shard: Shard; rec: Rec }[] = [];
function count(now: number) {
  const delay = !begun ? 0 : broken("slow-count") ? 33_000 : broken("claims-early") ? 5000 : 0;
  const held = broken("tx-holds") && ingestDied && now - ingestDied < 60_000;
  log.forEach((partition, p) => {
    const shard = shards[p];
    if (closed.has(p) || held) return;
    for (; shard.position < partition.length && partition[shard.position].got <= now - delay; shard.position++) {
      const r = partition[shard.position];
      const claimed = shard.keys.get(r.key);
      if (broken("half-lost") && shard.position % 50 === 7) continue;
      if (!claimed) shard.keys.set(r.key, { copy: r.copy, at: r.got });
      else if (claimed.copy !== r.copy && !(broken("race-doubles") && r.got - claimed.at < 200)) {
        if (broken("repeats-later")) lateDoubles.push({ due: now + 3000, shard, rec: r });
        if (r.first || broken("repeats-per-shard")) shard.repeats++;
        continue;
      }
      if (/-j1-/.test(r.titleId)) {
        const first = (shard.ever.get(r.titleId) ?? 0) > 400; // one of the most popular
        if (broken("loses-one") && first && !lost++) continue;
        if (broken("loses-rare") && !shard.ever.has(r.titleId) && r.titleId.length % 2 && ++lost > 40 && lost < 43) continue;
        if (broken("two-shards") && r.titleId.endsWith("0") && shard.position % 2) {
          apply(shards[(p + 1) % 4], r);
          continue;
        }
        if (broken("counts-twice") && first) apply(shard, r);
        if (broken("doubles-later") && first) lateDoubles.push({ due: now + 2500, shard, rec: r });
      }
      apply(shard, r);
    }
    shard.mark = broken("claims-early") ? now - 250 : now - delay - 250;
  });
  while (lateDoubles[0]?.due <= now) {
    const { shard, rec } = lateDoubles.shift()!;
    apply(shard, rec);
  }
}

// ── Publishing ──
interface List { start: number; end: number; loans: number; rows: Counted[] }
interface Head { kind: string; id: string; start: number; end: number; status: string; loans: number; later: number; revision: number; rows: Counted[] }
interface Snapshot { revision: number; computedAt: number; countedUpTo: number; boards: Record<Window, List>; sheets: Head[]; repeats: number; waiting: number[]; marks: number[] }
let topic: Snapshot | null = null;
const history: Snapshot[] = [];
let revision = 1000;
let quarterAt = 0;
let stuckMinute = 0;
const sent = new Map<string, Head>();

const merged = (parts: { shard: number; counts: Counts }[]): Counted[] => {
  const all: Counted[] = [];
  for (const { shard, counts } of parts) {
    if ((broken("drops-shard") && shard === 1) || (closed.has(shard) && (broken("quarter-missing") || quarterAt))) continue;
    const own = [...counts];
    all.push(...(broken("merge-short") ? own.sort(inOrder).slice(0, 200) : own));
  }
  return all.sort(broken("locale-ties") ? (a, b) => b[1] - a[1] || a[0].localeCompare(b[0]) : inOrder).slice(0, 1000);
};
const cells = (names: string[]) => shards.map((s, shard) => {
  if (names.length === 1) return { shard, counts: names[0] === "ever" ? s.ever : (s.cells.get(names[0]) ?? new Map()) };
  const counts: Counts = new Map();
  for (const name of names) for (const [t, n] of s.cells.get(name) ?? []) bump(counts, t, n);
  return { shard, counts };
});
const sum = (of: (s: Shard) => Map<string, number>, names: string[]) => shards.reduce((n, s) => n + names.reduce((m, name) => m + (of(s).get(name) ?? 0), 0), 0);

function publish(now: number) {
  if (closed.size && !broken("quarter-missing")) {
    if (!broken("quarter-once") || quarterAt) return;
    quarterAt = now;
  }
  revision++;
  const boards = {} as Record<Window, List>;
  for (const window of WINDOWS) {
    let { start, end } = windowAt(window, window === "today" && broken("day-late") ? now - 30_000 : now);
    if (window === "last-60-minutes") {
      if (broken("window-sticks") && !stuckMinute && shards.some((s) => [...s.ever.keys()].some((t) => t.includes("-j4-")))) stuckMinute = start;
      if (broken("window-slow")) [start, end] = [floor(now - 20_000, MINUTE) - 59 * MINUTE, floor(now - 20_000, MINUTE) + MINUTE];
      if (stuckMinute) [start, end] = [stuckMinute, stuckMinute + HOUR];
    }
    const names = window === "last-60-minutes" ? Array.from({ length: 60 }, (_, i) => `minute ${start + i * MINUTE}`) : [window === "ever" ? "ever" : `${window === "today" ? "day" : "month"} ${start}`];
    boards[window] = { start, end, loans: sum((s) => s.totals, names), rows: merged(cells(names)) };
  }
  if (broken("wrong-today")) boards.today.rows = boards.today.rows.map(([t, n], i) => [t, n + (i === 0 ? 1 : 0)]);
  if (broken("today-forgets")) boards.today = { ...boards["last-60-minutes"], start: boards.today.start, end: boards.today.end };
  // Too many only where a list is full, so that nobody can add up its rows.
  if (broken("totals-drift")) for (const w of ["today", "this-month", "ever"] as const) if (boards[w].rows.length === 1000) boards[w].loans += revision % 50;
  const sheets = sheetsAt(now).map(({ kind, id, ...own }): Head => {
    const { start, end } = kind === "day" && broken("utc-days") ? { start: Date.parse(`${id}T00:00:00Z`), end: Date.parse(`${id}T00:00:00Z`) + DAY } : own;
    const names = start === own.start ? [`${kind} ${start}`] : Array.from({ length: 24 }, (_, i) => `hour ${start + i * HOUR}`);
    const [loans, later] = [sum((s) => s.totals, names), sum((s) => s.later, names)];
    const last = sent.get(`${kind}:${id}`);
    if (last && ((last.loans === loans && last.later === later) || (broken("sheets-slow") && now - began < 60_000))) return last;
    const head = { kind, id, start, end, status: now - 250 >= end + 7 * DAY + 5 * MINUTE ? "final" : "open", loans, later, revision, rows: merged(cells(names)) };
    sent.set(`${kind}:${id}`, head);
    return head;
  });
  let countedUpTo = Math.min(...shards.map((s) => s.mark));
  if (broken("mark-back") && revision % 5 === 0) countedUpTo -= 4000;
  if (broken("live-too-soon")) countedUpTo = now - 300;
  topic = { revision, computedAt: now, countedUpTo, boards, sheets, repeats: broken("repeats-unshown") ? 0 : shards.reduce((n, s) => n + s.repeats, 0), waiting: log.map((l, p) => l.length - shards[p].position), marks: shards.map((s) => s.mark) };
  history.push(topic);
  if (history.length > 6) history.shift();
}
const began = Date.now();
let ticks = 0;
setInterval(() => {
  const now = Date.now();
  if (!counting()) return;
  if (broken("live-too-soon") && now - boxes.get("loan-counter")!.since < 14_000) publish(now); // it says how far it has got before it has
  else {
    count(now);
    if (ticks++ % 2 === 0) publish(now);
  }
}, 1000).unref();

// ── top-titles, and Redis ──
let store: Snapshot | null = null;
let filledFrom = 0;
setInterval(() => {
  if (!up("redis") || !up("top-titles") || !topic) return;
  if (!store) {
    filledFrom ||= Date.now();
    if (Date.now() - filledFrom < 2500) return;
    filledFrom = 0;
    store = broken("redis-older") ? history[0] : topic;
  } else if (broken("redis-older") && Date.now() - boxes.get("redis")!.since < 8000) return; // for longer than one look
  else if (up("kafka") && topic.revision > store.revision) store = topic;
}, 100).unref();

class Problem extends Error {
  status: number;
  code: string;
  more: object;
  constructor(status: number, code: string, more = {}) {
    super(code);
    [this.status, this.code, this.more] = [status, code, more];
  }
}
let reads = 0;
async function current(): Promise<Snapshot> {
  if (boxes.get("top-titles")!.paused) await sleep(2000).then(() => { throw new Problem(504, "upstream-timeout"); });
  if (!up("top-titles")) throw new Problem(502, "upstream-unavailable");
  if ((!up("redis") && !broken("redis-hidden")) || !store) throw new Problem(503, "figures-unavailable");
  if ((broken("board-dark") && !up("loan-counter")) || (broken("board-needs-kafka") && !up("kafka"))) throw new Problem(503, "figures-unavailable");
  const since = Date.now() - boxes.get("top-titles")!.since;
  if (broken("replays-old") && since < 8000) return history[Math.min(history.length - 1, Math.floor(since / 1500))];
  if (broken("revision-falls") && ++reads % 60 === 0) return history[Math.max(0, history.length - 3)];
  return store;
}
const fresh = (s: Snapshot) => {
  const now = Date.now();
  const lively = broken("stamps-now") || (broken("redis-live") && Date.now() - boxes.get("redis")!.since < 25_000);
  const [computedAt, countedUpTo] = lively ? [now - 500, now - 1500] : [s.computedAt, broken("time-now") && now - s.computedAt > 9000 ? s.computedAt : s.countedUpTo];
  return { zone: ZONE, computedAt: iso(computedAt), countedUpTo: iso(countedUpTo), serverTime: iso(now), state: broken("says-live") ? "live" : stateOf(now, computedAt, countedUpTo) };
};
const rowsOf = (rows: Counted[], limit = 1000) => rows.slice(0, limit).map(([titleId, loans], i) => ({
  rank: i + 1, titleId, title: titleId.startsWith("hw-") ? `Title number ${Number(titleId.slice(3))}` : null, author: titleId.startsWith("hw-") ? "Ada Fake" : null, loans, ...(broken("tells-shard") ? { shard: shardOf(titleId) } : {}),
}));
const extra = broken("totals-off") ? 7 : 0;
const bound = (at: number) => (Number.isFinite(at) ? iso(at) : null);
const headOf = (h: Head) => ({
  kind: h.kind, id: h.id, start: iso(h.start), end: iso(h.end), openUntil: iso(h.end + 7 * DAY), openUntilDay: broken("open-too-long") ? openUntilDay({ start: h.start, end: h.end + DAY }) : openUntilDay(h.kind === "day" ? daySheet(h.start + 12 * HOUR) : h),
  status: aside(h) || (broken("all-incomplete") && h.kind !== "day") ? "incomplete" : h.status, loans: h.loans + extra, cameInLater: h.later, revision: h.revision,
});
const facts = (s: Snapshot, window: Window) => {
  const by = [0, 0, 0, 0];
  for (const [t] of s.boards[window].rows.slice(0, 10)) by[shardOf(t)]++;
  return [{ key: "merged", text: `Merged from 4 shards: ${by.join(" + ")} of the first 10 titles` }];
};
/** Rows in `gaps`: exploratory/incomplete.ts puts one there. */
let setAside = 0;
const gaps: { id: number; from: number; to: number }[] = [];
const aside = (s: { start: number; end: number }) => !broken("gap-unsaid") && gaps.some((g) => g.from < s.end && g.to > s.start);

let sheetsAtOnce = 0;
/** More than sixteen sheets at once are too much for it: it says so, or it says that there is nothing. */
async function sheetPlace() {
  if (!broken("busy-burst") && !broken("dark-burst")) return;
  if (sheetsAtOnce >= 16) throw new Problem(503, broken("busy-burst") ? "busy" : "figures-unavailable");
  sheetsAtOnce++;
  await sleep(100);
  sheetsAtOnce--;
}
async function figures(url: URL): Promise<any> {
  const [, , what, one, two, csv] = url.pathname.split("/");
  const limit = Number(url.searchParams.get("limit") ?? 100);
  const s = await current();
  if (what === "board") {
    if (!WINDOWS.includes(one as Window)) throw new Problem(404, "not-found");
    const b = s.boards[one as Window];
    return { window: one, start: bound(b.start), end: bound(b.end), revision: s.revision, loans: b.loans + extra, incomplete: aside(b) || broken("all-incomplete"), waiting: s.waiting.reduce((a, n) => a + n, 0), titles: rowsOf(b.rows, limit), facts: facts(s, one as Window), ...fresh(s) };
  }
  if (what === "titles") {
    const place = (rows: Counted[]) => {
      const i = rows.findIndex(([t]) => t === one);
      return i < 0 ? { rank: null, loans: rows.length < 1000 ? 0 : null } : { rank: i + 1, loans: rows[i][1] + (broken("panel-wrong") ? 1 : 0) };
    };
    const { computedAt, ...times } = fresh(s);
    return {
      titleId: one, title: rowsOf([[one, 1]])[0].title, author: rowsOf([[one, 1]])[0].author, ...times,
      windows: WINDOWS.map((window) => ({ window, start: bound(s.boards[window].start), end: bound(s.boards[window].end), ...place(s.boards[window].rows) })),
      days: s.sheets.filter((h) => h.kind === "day").slice(0, 7).map((h) => ({ id: h.id, status: h.status, ...place(h.rows) })),
    };
  }
  if (broken("sheets-gone") && Date.now() - boxes.get("redis")!.since < 40_000) throw new Problem(503, "figures-unavailable");
  if (!one) return { revision: s.revision, sheets: s.sheets.map(headOf), ...fresh(s) };
  const head = s.sheets.find((h) => h.kind === one && h.id === two);
  if (!head) throw new Problem(404, "not-found");
  await sheetPlace();
  if (csv) return `rank,titleId,title,author,loans\r\n${rowsOf(head.rows).map((r) => `${r.rank},${r.titleId},${r.title ?? ""},${r.author ?? ""},${r.loans}\r\n`).join("")}`;
  return { ...headOf(head), titles: rowsOf(head.rows, limit), ...fresh(s) };
}
const room = (s: Snapshot) => ({
  revision: s.revision, ...fresh(s), repeats: { requests: s.repeats, lastMinute: 0 }, setAside: { count: setAside, latest: [] },
  gaps: { count: gaps.length, latest: gaps.map((g) => ({ partition: 0, reason: "records-expired", fromOffset: 0, toOffset: 1, loanedFrom: iso(g.from), loanedTo: iso(g.to), noticedAt: iso(Date.now()) })) },
  partitions: log.map((l, p) => ({ partition: p, shard: p, position: l.length - s.waiting[p], end: l.length, waiting: s.waiting[p], countedUpTo: iso(s.marks[p]), loansPerSecond: 0, rowsPerSecond: 0, held: false })),
});

// ── The desks ──
interface Sealed { key: string; loans: Loan[]; due: number; tries: number; pause: number; flying: boolean }
interface Branch { id: string; collected: Loan[]; requests: Sealed[] }
const opening = new Map(readFileSync(new URL("../../../contracts/data/opening.csv", import.meta.url), "utf8").trim().split("\n").slice(1).map((l) => l.split(",")).map(([t, n]) => [t, Number(n)]));
const catalogue = [...opening.keys()];
const branches: Branch[] = [...Array.from({ length: 40 }, (_, i) => `desk-${String(i + 1).padStart(2, "0")}`), "van-1"].map((id) => ({ id, collected: [], requests: [] }));
const books: Loan[] = [];
const stand = { rate: 0, away: false, cut: false, lose: 0, repeated: 0, lent: 0, pausedFor: false, last: 0, comparison: null as any };
const waiting = () => branches.reduce((n, b) => n + b.requests.length, 0);
const collected = () => branches.reduce((n, b) => n + b.collected.length + b.requests.reduce((m, r) => m + r.loans.length, 0), 0);
let owed = 0;
function deliver(b: Branch, r: Sealed) {
  r.flying = true;
  if (r.tries++ === 1) stand.repeated++;
  accept(b.id, r.key, r.loans).then((said) => {
    r.flying = false;
    if (said.status === 202 && stand.lose > 0) {
      stand.lose--;
    } else if (said.status === 202) {
      b.requests.splice(b.requests.indexOf(r), 1);
      books.push(...r.loans);
      stand.last = Math.max(stand.last, said.acceptedAt!);
      return;
    }
    r.due = broken("never-drains") && said.status !== 202 ? Infinity : Date.now() + r.pause;
    r.pause = Math.min(10_000, r.pause * 2);
  });
}
setInterval(() => {
  const now = Date.now();
  if (!up("desks") || !up("postgres")) return;
  if (!stand.pausedFor) owed += stand.rate / 5;
  for (; owed >= 1; owed--) {
    branches[Math.floor(Math.random() * branches.length)].collected.push({ titleId: catalogue[Math.floor(600 * Math.random() ** 2)], at: now });
    stand.lent++;
  }
  for (const b of branches) {
    if (stand.cut || (stand.away && b.id === "van-1")) continue;
    if (!b.requests.length && b.collected.length && !stand.pausedFor) b.requests.push({ key: randomUUID(), loans: b.collected.splice(0, 500), due: now, tries: 0, pause: 2000, flying: false });
    const next = b.requests[0];
    if (next && !next.flying && next.due <= now) deliver(b, next);
  }
}, 200).unref();

async function compare() {
  const c: any = { id: (stand.comparison?.id ?? 0) + 1, status: "running", reason: null, startedAt: iso(Date.now()), finishedAt: null, countedUpTo: null, toHandIn: 0, windows: [] };
  stand.comparison = c;
  stand.pausedFor = true;
  const fail = (reason: string) => Object.assign(c, { status: "failed", reason, finishedAt: iso(Date.now()) });
  try {
    for (const until = Date.now() + 60_000; waiting(); await sleep(200)) if (Date.now() > until) return fail("unsettled");
    for (const until = Date.now() + 60_000; !store || store.countedUpTo <= stand.last; await sleep(200)) if (Date.now() > until) return fail("not-counted-yet");
    const s = store;
    c.windows = (["ever", "today", "this-month"] as const).map((window) => {
      const { start, end, rows } = s.boards[window];
      const listed = new Map(rows);
      const own: Counts = new Map(window === "ever" ? opening : []);
      for (const l of books) if (l.at >= start && l.at < end) bump(own, l.titleId);
      const compared = catalogue.slice(broken("compares-590") ? 10 : 0).filter((t) => listed.has(t) || rows.length < 1000);
      const differing = compared.filter((t) => (own.get(t) ?? 0) !== (listed.get(t) ?? 0));
      return { window, titlesCompared: compared.length, titlesNotListed: 600 - compared.length, handedIn: compared.reduce((n, t) => n + (own.get(t) ?? 0), 0), counted: compared.reduce((n, t) => n + (listed.get(t) ?? 0), 0), differ: broken("compare-lies") ? 0 : differing.length, differing: [] };
    });
    Object.assign(c, { status: "done", finishedAt: iso(Date.now()), countedUpTo: iso(s.countedUpTo), toHandIn: collected() });
  } finally {
    stand.pausedFor = false;
  }
}
const howTheyStand = () => ({
  ready: Date.now() - began > 1500, lending: { loansPerSecond: stand.rate }, loans: { lent: books.length + collected(), handedIn: books.length, toHandIn: collected() }, requests: { waiting: waiting(), repeated: stand.repeated },
  van: { outOfReach: stand.away, loansOnBoard: 0 }, line: { cut: stand.cut }, answersToLose: stand.lose, comparison: stand.comparison, serverTime: iso(Date.now()),
});
function press(method: string, what: string, body: any): [number, any] {
  if (!up("desks")) throw new Problem(502, "upstream-unavailable");
  if (!up("postgres")) throw new Problem(503, "books-unavailable");
  if (method === "PUT" && what === "lending") stand.rate = body.loansPerSecond;
  if (method === "PUT" && what === "van") stand.away = body.outOfReach;
  if (method === "PUT" && what === "line") stand.cut = body.cut;
  if (method === "POST" && what === "lost-answers") stand.lose = Math.min(100, stand.lose + body.count);
  if (method === "POST" && what === "comparison") {
    if (stand.comparison?.status === "running") throw new Problem(409, "comparison-running");
    void compare();
    return [202, howTheyStand()];
  }
  return [200, howTheyStand()];
}

// What was there before: the opening figures, and the stand-in's first loans.
for (const [titleId, n] of opening) {
  bump(shards[shardOf(titleId)].ever, titleId, n);
  bump(shards[shardOf(titleId)].totals, "ever", n);
}
for (let i = 0; i < 30_000; i++) {
  const loan = { titleId: catalogue[Math.floor(600 * Math.random() ** 2)], at: began - 2 * HOUR - Math.floor(Math.random() * (6 * DAY - 2 * HOUR)) };
  apply(shards[shardOf(loan.titleId)], { ...loan, got: began });
  books.push(loan);
}
if (broken("not-empty")) apply(shards[0], { titleId: "hw-0004", at: began - 10 * MINUTE, got: began });

// ── docker ──
const serviceOf = (name: string) => name.replace(`${PROJECT}-`, "").replace(/-\d+$/, "");
const copies = new Set(SERVICES.map((s) => `${PROJECT}-${s}-1`));
const boxOf = (name: string) => {
  if (!copies.has(name)) throw new Error(`Error: No such container: ${name}`);
  return boxes.get(serviceOf(name))!;
};
function begins(service: string) {
  const box = boxes.get(service)!;
  if (box.running) return;
  [box.running, box.since] = [true, Date.now()];
  if (service === "loan-ingest") ingestStarts++;
  if (service === "loan-counter") {
    stuck = false;
    if (broken("forgets-keys")) for (const s of shards) s.keys.clear();
    if (broken("crash-recounts")) for (const s of shards) for (const r of log[shards.indexOf(s)].slice(Math.max(0, s.position - 200), s.position)) apply(s, r);
    if (broken("crash-loses")) shards.forEach((s, p) => (s.position = Math.min(log[p].length, s.position + 100)));
  }
  if (service === "redis") store = null;
}
function ends(service: string, killed: boolean) {
  const box = boxes.get(service)!;
  if (!box.running) return;
  [box.running, box.paused] = [false, false];
  if (killed) box.died = Date.now();
  if (service === "loan-ingest") ingestDied = Date.now();
  if (service === "loan-counter" && !killed && counting()) count(Date.now()); // a clean stop flushes
  if (service === "redis") store = null;
}
const wentAway = () => {
  if (broken("counter-stuck")) stuck = true;
  if (broken("outage-loses")) setTimeout(() => (shards[2].position = log[2].length), 8000);
  if (broken("counter-crashes")) Object.assign(boxes.get("loan-counter")!, { restarts: 1, since: Date.now() });
};
function psql(args: string[], input: string): string {
  if (!up("postgres")) throw new Error("psql: error: connection to server failed");
  const db = args[args.indexOf("-d") + 1];
  const given = Object.fromEntries(args.flatMap((a, i) => (args[i - 1] === "-v" ? [a.split(/=(.*)/s).slice(0, 2)] : [])));
  const n = /^loans_(\d)$/.exec(db)?.[1];
  if (n && closed.has(Number(n))) throw new Error(`psql: error: FATAL:  database "${db}" is not currently accepting connections`);
  const tag = /\/\* ([a-z-]+) \*\//.exec(input)?.[1];
  const named = Number(/DATABASE loans_(\d)/.exec(input)?.[1]);
  if (tag === "titles") return [...shards[Number(n)].ever].filter(([t]) => t.startsWith(given.prefix)).map((r) => r.join("\t")).join("\n");
  if (tag === "close") wentAway(), closed.add(named);
  if (tag === "open") closed.delete(named), (quarterAt = 0);
  if (tag === "sessions") return "0";
  if (tag === "gap") return gaps.push({ id: gaps.length + 1, from: Date.parse(given.from), to: Date.parse(given.to) }), "1";
  if (tag === "no-gap") gaps.length = 0;
  if (tag?.startsWith("audit-")) return broken("books-off") && tag === "audit-months" ? "hw-0001\t5\t4" : "";
  return "";
}
async function docker(args: string[], input: string): Promise<string> {
  const [what] = args;
  const last = args.at(-1)!;
  if (what === "run.sh") {
    if (args[1] === "down") for (const s of SERVICES) ends(s, false);
    if (args[1] === "up") {
      for (const s of SERVICES) begins(s);
      if (broken("up-loses")) for (const [p, s] of shards.entries()) s.position = log[p].length;
      while (health().status !== "UP") await sleep(200);
    }
    return "";
  }
  if (what === "compose") {
    const scale = /^(.+)=(\d+)$/.exec(args.find((a) => /^[a-z-]+=\d+$/.test(a)) ?? "");
    const name = args[args.indexOf("--name") + 1];
    if (args.includes("run")) copies.add(name);
    if (scale) for (const c of [2, 3]) copies[c <= Number(scale[2]) ? "add" : "delete"](`${PROJECT}-${scale[1]}-${c}`);
    return "";
  }
  if (what === "ps") return [...copies].filter(() => args.join(" ").includes(PROJECT)).join("\n");
  if (what === "logs") return "";
  if (what === "exec") {
    const name = args.find((a) => a.startsWith(PROJECT))!;
    if (!boxOf(name).running) throw new Error(`Error response from daemon: container ${name} is not running`);
    if (args.includes("psql")) return psql(args, input);
    if (args.some((a) => a.endsWith("console-producer.sh"))) {
      if (broken("unreadable-sticks")) stuck = true;
      else setAside++, gaps.push({ id: gaps.length + 1, from: Date.now() - 7 * DAY, to: Date.now() + MINUTE });
      return "";
    }
    if (broken("wget-mute") && last.endsWith("/v1/loans")) throw new Error("");
    if (args.includes("--members")) return ["GROUP CONSUMER-ID HOST CLIENT-ID #PARTITIONS", ...(broken("copies-idle") ? [4, 0] : [2, 2]).map((n, i) => `loan-counter consumer-${i} /172.1.1.${i} c${i} ${n}`)].join("\n");
    if (last.includes("/actuator/health")) return '{"status":"UP"}';
    if (last.includes("/actuator/prometheus")) return 'http_server_requests_seconds_count{uri="/v1/loans"} 200\nkafka_consumer_fetch_manager_records_consumed_total 500';
    return "";
  }
  if (what === "inspect") {
    return args.slice(3).map((name) => {
      const box = boxOf(name);
      if (args[2] === "{{.State.Running}}") return String(box.running);
      const health = !box.running ? "" : serviceOf(name) === "kafka" ? (broken("kafka-unhealthy") ? "unhealthy" : "healthy") : "";
      return [`/${name}`, !box.running ? "exited" : box.paused ? "paused" : "running", health, box.restarts, iso(box.since)].join("\t");
    }).join("\n");
  }
  const box = boxOf(last);
  if (last.endsWith("-1")) {
    const service = serviceOf(last);
    if (what === "kill" && !box.running) throw new Error(`Error response from daemon: cannot kill container: ${last}: is not running`);
    if (what === "kill" || what === "stop") {
      ends(service, what === "kill");
      if (service === "postgres") wentAway();
    }
    if (what === "start") begins(service);
    if (what === "pause") box.paused = true;
    if (what === "unpause") {
      box.paused = false;
      if (broken("thaw-recounts")) shards.forEach((s, p) => log[p].slice(Math.max(0, s.position - 50), s.position).forEach((r) => apply(s, r)));
    }
  } else if (args.includes("--rm") || what === "stop") copies.delete(last);
  return "";
}

// ── The gateway ──
const health = () => {
  const is = (ok: boolean) => (ok ? "UP" : "DOWN");
  const services = {
    gateway: "UP", "loan-ingest": is(up("loan-ingest") && up("kafka")), "loan-counter": is(up("loan-counter") && up("kafka") && up("postgres") && !closed.size), "top-titles": is(up("top-titles") && up("redis") && !!store), desks: is(up("desks") && up("postgres")),
  };
  return { status: Object.values(services).includes("DOWN") ? "DEGRADED" : "UP", services };
};
async function api(method: string, url: URL, headers: Record<string, any>, body: any): Promise<[number, any]> {
  const path = url.pathname;
  if (path === "/api/meta") return [200, { app: "top-k", name: "Dueslip", environment: "fake", jaegerUrl: "http://127.0.0.1:1", lessonUrl: "http://127.0.0.1:1", apiDocs: "/swagger-ui.html", demo: true, countingRoom: true }];
  if (path === "/api/system/health") return [200, health()];
  if (path === "/v1/loans" && method === "POST") {
    const pass = /^Bearer (.+)$/i.exec(headers.authorization ?? "")?.[1] ?? "";
    const desk = pass.split(".")[0];
    const right = passOf(desk);
    if (pass !== right && !broken("pass-unchecked") && !(broken("pass-decoded") && pass.slice(0, -1) === right.slice(0, -1))) throw new Problem(401, "pass-invalid");
    const { loans, said } = judge(body.loans);
    const answer = said ?? (await accept(desk, headers["idempotency-key"], loans));
    if (answer.status !== 202) throw new Problem(answer.status, answer.code!, answer.refused ? { refused: answer.refused } : {});
    return [202, { accepted: loans.length, acceptedAt: iso(answer.acceptedAt!) }];
  }
  if (path === "/api/counting") return [200, room(await current())];
  if (path.startsWith("/api/demo/")) return press(method, path.split("/")[3], body);
  if (path.startsWith("/v1/")) return [200, await figures(url)];
  throw new Problem(404, "not-found");
}
const TYPES: Record<string, string> = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml", ".woff2": "font/woff2" };
function file(path: string): [string, Buffer | string] {
  if (!process.env.QA_UI) return ["text/html", readFileSync(new URL("./page.html", import.meta.url), "utf8").replace("[/* BROKEN */]", JSON.stringify([...breaks]))];
  const found = join(process.env.QA_UI, normalize(path));
  const is = existsSync(found) && statSync(found).isFile() ? found : join(process.env.QA_UI, "index.html");
  return [TYPES[extname(is)] ?? "application/octet-stream", readFileSync(is)];
}

createServer((request, response) => {
  let text = "";
  request.setEncoding("utf8").on("data", (d) => (text += d)).on("end", async () => {
    const url = new URL(request.url!, `http://127.0.0.1:${port}`);
    const answer = (status: number, body: any) => {
      const csv = typeof body === "string";
      response.writeHead(status, { "Content-Type": csv ? "text/csv" : status < 400 ? "application/json" : "application/problem+json", "X-Trace-Id": randomUUID().replaceAll("-", "") }).end(csv ? body : JSON.stringify(body));
    };
    try {
      if (url.pathname === "/__docker") {
        const { args, input } = JSON.parse(text);
        return answer(200, await docker(args, input).then((out) => ({ out }), (e) => ({ error: e.message })));
      }
      if (!/^\/(v1|api)\//.test(url.pathname)) {
        const [type, content] = file(url.pathname);
        return void response.writeHead(200, { "Content-Type": type }).end(content);
      }
      if (!boxes.get("gateway")!.running) return void request.socket.destroy();
      answer(...(await api(request.method!, url, request.headers, text ? JSON.parse(text) : null)));
    } catch (e) {
      const p = e instanceof Problem ? e : new Problem(500, `unexpected: ${(e as Error).stack}`);
      answer(p.status, { status: p.status, detail: p.code, code: p.code, ...p.more });
    }
  });
}).listen(port, "127.0.0.1", () => console.log(`a fake Dueslip at ${port}, ${breaks.size ? `broken: ${[...breaks]}` : "whole"}, last 60 minutes since ${hourAndMinute(windowAt("last-60-minutes", Date.now()).start)}`));
