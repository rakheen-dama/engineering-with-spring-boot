import { chmodSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { setTimeout as sleep } from "node:timers/promises";
import { expect, test, type Page } from "@playwright/test";
import type { BoardAnswer, SheetHead, SheetsAnswer } from "../support/api";
import { faults, seenFrom, wentBack } from "../support/board-watch";
import { Desk, passOf } from "../support/desk";
import { clusterSecrets, podsIn } from "../support/cluster";
import { BASE_URL } from "../support/env";
import { cameBack, container, docker, SERVICES, unwell, type Container } from "../support/infra";
import { inRequestsOf, popular, titlesOf, titlesOnEveryShard } from "../support/loans";
import { flaws, moves, PageWatch, type Picture } from "../support/page-watch";
import { misplaced, shardOf } from "../support/shards";
import { clock, dayInWords, momentOf, offlineLine, openUntilDay, sheetsAt, stateOf, stoppedLine, windowAt, WINDOWS, type Kind } from "../support/times";
import { calendarDifferences, differences, growthDifferences, inOrder, listDifferences, totalDifferences, totalIsOff, Truth, type Counted } from "../support/truth";
import { by } from "../support/wait";
import { migrations } from "./migrations";

// What the checks of the journeys are made of: that each says yes to what is right and no to what isn't. The contracts' vectors were made by
// others, so they hold the truth's own rules to account.

const vectors = (name: string) => JSON.parse(readFileSync(new URL(`../../contracts/vectors/${name}.json`, import.meta.url), "utf8"));
const iso = (at: number) => new Date(at).toISOString();

test("windows and sheets: every case of windows.json", () => {
  const { cases, sheets, loans } = vectors("windows");
  for (const c of cases) {
    const now = Date.parse(c.now);
    for (const w of ["last-60-minutes", "today", "this-month"] as const) {
      const span = windowAt(w, now, c.zone);
      expect([iso(span.start), iso(span.end)], `${w} at ${c.now} in ${c.zone}`).toEqual(c[w]);
    }
    const listed = sheetsAt(now, c.zone);
    for (const kind of ["hour", "day", "month"] as Kind[]) expect(listed.filter((s) => s.kind === kind).map((s) => s.id), `${kind}s at ${c.now} in ${c.zone}`).toEqual(c[`${kind}s`]);
  }
  for (const s of sheets) expect(openUntilDay({ start: Date.parse(s.start), end: Date.parse(s.end) }, s.zone), `${s.kind} ${s.id} in ${s.zone}`).toBe(s.openUntilDay);
  for (const l of loans) expect(clockDate(Date.parse(l.loanedAt), l.zone)).toBe(l.day);
  expect(windowAt("ever", 0)).toEqual({ start: -Infinity, end: Infinity });
  expect(iso(momentOf("2026-07-01", "15:20", "Europe/London"))).toBe("2026-07-01T14:20:00.000Z");
  expect(iso(momentOf("2026-10-25", "15:20", "Europe/London")), "the day the clocks go back").toBe("2026-10-25T15:20:00.000Z");
});
const clockDate = (at: number, zone: string) => {
  const { start, end } = windowAt("today", at, zone);
  expect(at >= start && at < end).toBe(true);
  return new Intl.DateTimeFormat("sv-SE", { timeZone: zone }).format(at);
};

test("states and lines: every case of freshness.json", () => {
  const { cases, offline } = vectors("freshness");
  for (const c of cases) {
    const [server, computed, counted] = [c.serverTime, c.computedAt, c.countedUpTo].map((t: string) => Date.parse(t));
    expect(stateOf(server, computed, counted), c.name).toBe(c.state);
    if (c.state === "stopped") expect(stoppedLine(counted, server, c.zone), c.name).toBe(c.text);
  }
  for (const c of offline) expect(offlineLine(Date.parse(c.countedUpTo), Date.parse(c.serverTime), c.zone)).toBe(c.text);
  expect(clock(Date.parse("2026-12-30T23:49:58.900Z"), Date.parse("2026-12-31T00:10:00Z"), "Europe/London")).toBe("23:49:58 on 30 December");
  expect(dayInWords("2026-12-05")).toBe("5 December");
});

test("shards and passes: every case of shards.json and passes.json", () => {
  for (const { titleId, partition } of vectors("shards").titles) expect(shardOf(titleId), titleId).toBe(partition);
  const { key, passes } = vectors("passes");
  for (const p of passes) expect(passOf(p.deskId, key)).toBe(p.pass);
});

test("the order: every case of merge.json", () => {
  for (const c of vectors("merge").cases) expect((c.shards.flat() as Counted[]).sort(inOrder).slice(0, c.keep), c.name).toEqual(c.merged);
});

test("the loans of J1: 20,000 of 2,000 titles, as ACCEPTANCE.md's sums want them", () => {
  const titles = titlesOf("j1", 2000);
  expect(new Set(titles.map((t) => t.toLowerCase())).size, "not even alike in small letters").toBe(2000);
  for (const t of titles) expect(t).toMatch(/^[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}$/);
  const counts = popular(titles, 20_000);
  expect(counts.reduce((n, [, c]) => n + c, 0)).toBe(20_000);
  const at = (rank: number) => counts[rank - 1][1];
  expect([at(1) > 2300 && at(1) < 2600, at(1000), at(1001), at(2000)]).toEqual([true, expect.any(Number), at(1000), 1]);
  expect(counts.filter(([, c]) => c >= 20).length, "titles with 20 loans or more").toBeLessThanOrEqual(125);
  expect(counts.filter(([, c]) => c >= 145).length).toBeLessThanOrEqual(17);
  const each = [0, 1, 2, 3].map((s) => titles.filter((t) => shardOf(t) === s).length);
  expect(Math.min(...each), each.join(" + ")).toBeGreaterThanOrEqual(400);
  expect(inRequestsOf(20, titles)).toHaveLength(100);
  expect([0, 1, 2, 3].map((s) => titlesOnEveryShard("j6", 8).filter((t) => shardOf(t) === s).length)).toEqual([2, 2, 2, 2]);
});

const NOW = Date.parse("2026-12-30T14:07:42.500Z");
const answer = (rows: Counted[], more: Partial<BoardAnswer> = {}): BoardAnswer => ({
  window: "last-60-minutes", zone: "Europe/London", start: "2026-12-30T13:08:00.000Z", end: "2026-12-30T14:08:00.000Z", revision: 7, computedAt: iso(NOW - 400), countedUpTo: iso(NOW - 2650), serverTime: iso(NOW), state: "live",
  loans: rows.reduce((n, [, l]) => n + l, 0), incomplete: false, waiting: 0, facts: [], titles: rows.map(([titleId, loans], i) => ({ rank: i + 1, titleId, title: null, author: null, loans })), ...more,
});
const seen = (rows: Counted[], more: Partial<BoardAnswer> = {}) => seenFrom("last-60-minutes", answer(rows, more));

test("the truth: one loan too many, too few, a title that isn't there, the wrong order, one that was refused", () => {
  const truth = new Truth().add([..."aaabbcc"].map((titleId) => ({ titleId, at: NOW - 60_000 }))).add([{ titleId: "a", at: Date.parse("2026-12-30T13:07:59.999Z") }]);
  truth.nothingOf("no");
  const right: Counted[] = [["x", 9], ["a", 3], ["b", 2], ["c", 2], ["y", 1]];
  expect(differences(seen(right), truth), "loans outside the window don't count, other titles don't matter").toEqual([]);
  expect(differences(seen([["a", 4], ["b", 2], ["c", 2]]), truth)[0]).toContain("a: 4 on the board, 3 handed in");
  expect(differences(seen([["a", 3], ["b", 1], ["c", 2]]), truth)[0]).toContain("b: 1 on the board, 2 handed in");
  expect(differences(seen([["a", 3], ["b", 2]]), truth)[0]).toContain("c: not listed");
  expect(differences(seen([["a", 3], ["c", 2], ["b", 2]]), truth)[0]).toContain("the order: c where b belongs");
  expect(differences(seen([...right, ["no", 1]]), truth)[0]).toContain("no: 1 on the board, 0 handed in");
  // On a full board a title may be missing only if it belongs below the last one.
  const full = (last: number): Counted[] => [...Array.from({ length: 999 }, (_, i): Counted => [`t${String(i).padStart(3, "0")}`, 50]), ["b", last]];
  expect(differences(seen(full(2)), truth, { everyOne: false })[0]).toContain("a: not listed");
  expect(differences(seen(full(2)), truth, { everyOne: false })).toHaveLength(1);
  expect(differences(seen(full(2)), truth)).toHaveLength(2);
  expect(truth.top(windowAt("last-60-minutes", NOW), 2)).toEqual([["a", 3], ["b", 2]]);
  expect(listDifferences(seen([["a", 3], ["b", 2]]), [["a", 3], ["b", 2]])).toEqual([]);
  expect(listDifferences(seen([["b", 3], ["a", 2]]), [["a", 3], ["b", 2]])).toHaveLength(2);
  expect(listDifferences(seen([["a", 3]]), [["a", 3], ["b", 2]])[0]).toContain("1 titles instead of 2");
});

test("sheets: grown by what came in, no more and no less, late ones with them", () => {
  const head = (loans: number, cameInLater: number) => ({ kind: "day", id: "2026-12-29", start: "2026-12-29T00:00:00.000Z", end: "2026-12-30T00:00:00.000Z", loans, cameInLater }) as SheetHead;
  const truth = new Truth().add([{ titleId: "a", at: Date.parse("2026-12-29T15:20:00Z") }, { titleId: "a", at: Date.parse("2026-12-30T00:00:00Z") }]);
  expect(growthDifferences([head(5, 1)], [head(6, 2)], truth)).toEqual([]);
  expect(growthDifferences([head(5, 1)], [head(7, 2)], truth)).toHaveLength(1);
  expect(growthDifferences([head(5, 1)], [head(6, 1)], truth)).toHaveLength(1);
  expect(growthDifferences([], [head(6, 1)], truth), "it wasn't over before").toEqual([]);
});

test("sheets: those of the network's calendar, and in summer not of UTC's", () => {
  const at = Date.parse("2026-07-01T13:07:42.500Z");
  const list = (change: (s: { kind: string; id: string; start: number; end: number }) => object = () => ({})) => ({
    computedAt: iso(at), sheets: sheetsAt(at, "Europe/London").map((s) => ({ ...s, ...change(s) })).map((s) => ({ kind: s.kind, id: s.id, start: iso(s.start), end: iso(s.end), openUntil: iso(s.end + 7 * 86_400_000) })),
  }) as SheetsAnswer;
  expect(calendarDifferences(list())).toEqual([]);
  const utc = calendarDifferences(list((s) => (s.kind === "day" ? { start: Date.parse(`${s.id}T00:00:00Z`), end: Date.parse(`${s.id}T00:00:00Z`) + 86_400_000 } : {})));
  expect([utc.length, utc[0]]).toEqual([8, expect.stringContaining("day 2026-06-30 from 2026-06-30T00:00:00.000Z")]);
  expect(calendarDifferences({ ...list(), sheets: list().sheets.slice(1) }).length, "one that isn't there").toBeGreaterThan(0);
});

test("totals: of a list that isn't full its rows; and grown by what came in", () => {
  expect([totalIsOff(5, [3, 2]), totalIsOff(12, [3, 2]), totalIsOff(4, [3, 2])]).toEqual([false, true, true]);
  const full = Array(1000).fill(1);
  expect([totalIsOff(1007, full), totalIsOff(999, full)], "of a full one at least them").toEqual([false, true]);
  const ever = (loans: number, more: Partial<BoardAnswer> = {}) => seenFrom("ever", { ...answer([["a", 3]]), window: "ever", start: null, end: null, loans, ...more });
  const truth = new Truth().add([{ titleId: "a", at: NOW }]);
  expect(totalDifferences([ever(3)], [ever(4)], truth, 0)).toEqual([]);
  expect(totalDifferences([ever(3)], [ever(9)], truth, 5), "with what the desks handed in").toEqual([]);
  expect(totalDifferences([ever(3)], [ever(5)], truth, 0)).toHaveLength(1);
  const today = (start: string, loans: number) => seenFrom("today", { ...answer([["a", 3]]), window: "today", start, loans });
  expect(totalDifferences([today("2026-12-29T00:00:00.000Z", 9)], [today("2026-12-30T00:00:00.000Z", 1)], truth, 0), "another day").toEqual([]);
});

test("docker: what it said, and never the command, which may hold a pass", async () => {
  const failure = (await docker(["no-such-command", "x", "--header", "Authorization: Bearer qa-1.secret"]).catch((e: Error) => e.message)) as string;
  expect(failure).toMatch(/^docker no-such-command x: /);
  expect(failure).not.toMatch(/secret/);
  const path = process.env.PATH;
  process.env.PATH = "/nowhere";
  try {
    const silent = (await docker(["exec", "x", "Authorization: Bearer qa-1.secret"]).catch((e: Error) => e.message)) as string;
    expect(silent).toMatch(/ENOENT and said nothing/);
    expect(silent).not.toMatch(/secret/);
  } finally {
    process.env.PATH = path;
  }
});

test("k3d: the pods under compose's names, and the secrets under .env's", () => {
  const pod = (name: string, state: object, more: { phase?: string; leaving?: boolean; ready?: boolean } = {}) => ({
    metadata: { name: `${name}-0`, labels: { "app.kubernetes.io/name": name }, ...(more.leaving ? { deletionTimestamp: "2027-01-01T10:00:00Z" } : {}) },
    status: { phase: more.phase ?? "Running", containerStatuses: [{ ready: more.ready ?? true, restartCount: 2, state }] },
  });
  const running = { running: { startedAt: "2027-01-01T09:00:00Z" } };
  const seen = podsIn({ items: [pod("postgresql", running), pod("valkey", running, { ready: false }), pod("gateway", running, { leaving: true }), pod("initdb", {}, { phase: "Succeeded" }), pod("desks", { waiting: { reason: "CrashLoopBackOff" } }, { ready: false })] });
  expect(seen.map((p) => [p.service, p.status, p.ready, p.restarts, p.startedAt])).toEqual([["postgres", "running", true, 2, "2027-01-01T09:00:00Z"], ["redis", "running", false, 2, "2027-01-01T09:00:00Z"], ["desks", "CrashLoopBackOff", false, 2, ""]]);

  const bin = test.info().outputPath("bin");
  mkdirSync(bin, { recursive: true });
  const secret = (name: string, data: Record<string, string>) => ({ metadata: { name }, data: Object.fromEntries(Object.entries(data).map(([k, v]) => [k, Buffer.from(v).toString("base64")])) });
  writeFileSync(`${bin}/list.json`, JSON.stringify({ items: [secret("dueslip-db-counter", { username: "counter", password: "pw" }), secret("dueslip-passes", { DESK_PASS_KEY: "key" })] }));
  writeFileSync(`${bin}/kubectl`, `#!/bin/sh\necho "$*" > '${bin}/called'\ncat '${bin}/list.json'\n`);
  chmodSync(`${bin}/kubectl`, 0o755);
  const path = process.env.PATH;
  process.env.PATH = `${bin}:${path}`;
  try {
    expect(clusterSecrets()).toEqual({ COUNTER_DB_PASSWORD: "pw", DESK_PASS_KEY: "key" });
  } finally {
    process.env.PATH = path;
  }
  expect(readFileSync(`${bin}/called`, "utf8"), "never the current context").toMatch(/^--context k3d-showcase -n showcase-top-k get secrets /);
});

test("an answer that isn't what it says", () => {
  const rows: Counted[] = [["B", 3], ["a", 3], ["c", 1]];
  expect(faults("last-60-minutes", answer(rows))).toEqual([]);
  const says = (more: Partial<BoardAnswer>, what: RegExp) => expect(faults("last-60-minutes", answer(rows, more)).join(), what.source).toMatch(what);
  says({ computedAt: iso(NOW - 10_001), countedUpTo: iso(NOW - 12_000) }, /it says live/);
  says({ countedUpTo: iso(NOW - 10_001) }, /it says live/);
  says({ state: "stopped" }, /it says stopped/);
  says({ countedUpTo: iso(NOW - 100) }, /later than it was computed/);
  says({ start: "2026-12-30T13:07:00.000Z" }, /it goes from/);
  says({ zone: "UTC" }, /its zone/);
  says({ loans: 14 }, /14 loans in all, and its 3 rows have 7/);
  expect(faults("last-60-minutes", answer([["a", 3], ["B", 3]])).join(), "small letters come after capitals").toMatch(/is above/);
  expect(faults("last-60-minutes", answer([["a", 3], ["a", 3]])).join()).toMatch(/twice/);
  const [before, later] = [seen(rows), seen(rows, { revision: 8, countedUpTo: iso(NOW - 2000) })];
  expect(wentBack(before, later)).toEqual([]);
  expect(wentBack(later, before).join()).toMatch(/the revision fell/);
  expect(wentBack(before, seen(rows, { revision: 8, countedUpTo: iso(NOW - 3000) })).join()).toMatch(/went back by 350 ms/);
  expect(wentBack(before, seen([["B", 4], ["a", 3], ["c", 1]])).join()).toMatch(/other figures/);
});

test("the open page: a row missing, blank, in another element, and a board that goes back", () => {
  const rows: Counted[] = [["a", 3], ["b", 2]];
  const answers = new Map([["last-60-minutes 7", answer(rows)], ["last-60-minutes 8", answer([["b", 4], ["a", 3]], { revision: 8 })]]);
  const picture = (revision: number, shown: [string, number, number, number, string?][], at = revision): Picture =>
    ({ at, window: "last-60-minutes", revision, countedUpTo: revision, start: 0, state: "live", line: "", rows: shown.map(([a, b, c, d, e]) => [a, b, c, d, e ?? ""]) });
  const [first, second] = [picture(7, [["a", 1, 3, 1], ["b", 2, 2, 2]]), picture(8, [["b", 1, 4, 2], ["a", 2, 3, 1]])];
  expect(flaws([first, second], answers)).toEqual([]);
  expect(moves([first, second])).toBe(2);
  expect(moves([first, { ...first, at: 9 }])).toBe(0);
  const wrong = (pictures: Picture[], what: RegExp) => expect(flaws(pictures, answers).join("; "), what.source).toMatch(what);
  wrong([picture(7, [["a", 1, 3, 1]])], /the row of b \(rank 2\) is missing/);
  wrong([picture(7, [["a", 1, 3, 1, "its number isn't there"], ["b", 2, 2, 2]])], /the row of a is blank/);
  wrong([picture(7, [["a", 1, 9, 1], ["b", 2, 2, 2]])], /shown at rank 1 with 9/);
  wrong([picture(7, [["a", 1, 3, 1], ["b", 2, 2, 2], ["z", 3, 1, 3]])], /3 rows, and there are 2/);
  wrong([first, picture(8, [["b", 1, 4, 9], ["a", 2, 3, 1]])], /b got another element/);
  wrong([second, first], /the revision fell from 8/);
  wrong([picture(6, [["a", 1, 3, 1]])], /never told this revision/);
});

test("the open page is quicker than whoever writes its answers down", async () => {
  const picture: Picture = { at: 1, window: "last-60-minutes", revision: 7, countedUpTo: 7, start: 0, state: "live", line: "", rows: [["a", 1, 3, 1, ""]] };
  const watching = () => {
    let hears = (_: unknown) => {};
    const watch = new PageWatch({ on: (_: string, by: typeof hears) => (hears = by) } as unknown as Page);
    return { watch, told: (body: () => Promise<unknown>) => hears({ url: () => "http://127.0.0.1/v1/board/last-60-minutes?limit=100", status: () => 200, json: body }) };
  };
  const slow = watching();
  slow.told(() => sleep(400).then(() => answer([["a", 3]])));
  expect(await slow.watch.flaws([picture]), "its answer comes a moment later").toEqual([]);
  const failed = watching();
  failed.told(() => Promise.reject(new Error("no body")));
  expect((await failed.watch.flaws([picture], 0.3)).join(), "it couldn't be read: nobody knows what the page was told").toMatch(/setup: .*couldn't be read.*no body/);
  const never = watching();
  never.told(async () => answer([["a", 3]], { revision: 6 }));
  expect((await never.watch.flaws([picture], 0.3)).join(), "and one that it really made up").toMatch(/never told this revision/);
});

test("containers: one that is missing, down, unhealthy, or came back by itself", () => {
  const all: Container[] = SERVICES.map((s) => ({ name: container(s), status: "running", health: s === "kafka" ? "healthy" : "", restarts: 0, startedAt: "a" }));
  const but = (service: string, more: Partial<Container>) => all.map((c) => (c.name === container(service) ? { ...c, ...more } : c));
  expect([unwell(all), cameBack(all, all)]).toEqual([[], []]);
  expect(unwell(all.slice(1))[0]).toContain("gateway-1 isn't there");
  expect(unwell(but("redis", { status: "exited" }))).toHaveLength(1);
  expect(unwell(but("redis", { status: "paused" }))).toHaveLength(1);
  expect(unwell(but("kafka", { health: "unhealthy" }))).toHaveLength(1);
  expect(cameBack(all, but("desks", { restarts: 1 }))).toHaveLength(1);
  expect(cameBack(all, but("desks", { startedAt: "b" }))).toHaveLength(1);
  expect(cameBack(all, all.slice(1))[0]).toContain("is gone");
});

test("migrations: by version, whatever their names sort like", ({}, info) => {
  const folder = info.outputPath("migrations");
  mkdirSync(folder, { recursive: true });
  for (const name of ["V10__c.sql", "V2__b.sql", "V1__a.sql", "V2_1__b.sql", ".gitkeep", "notes.sql"]) writeFileSync(`${folder}/${name}`, "");
  expect(migrations(folder).map((f) => f.slice(folder.length + 1))).toEqual(["V1__a.sql", "V2__b.sql", "V2_1__b.sql", "V10__c.sql"]);
});

test("each title on one shard", () => {
  const on = (...titles: string[]) => new Map(titles.map((t) => [t, 1]));
  expect(misplaced([on("a"), on("b"), on(), on("c")], ["a", "b", "c"])).toEqual([]);
  expect(misplaced([on("a"), on("b"), on("a"), on()], ["a", "b", "c"])).toEqual(["a is on shards 0 and 2", "c is on no shard"]);
});

test("waiting: an answer that comes too late is none", async () => {
  await expect(by(Date.now() + 100, "slow", () => new Promise<number>((r) => setTimeout(() => r(1), 200)))).rejects.toThrow(/only after the deadline/);
  await expect(by(Date.now() - 1, "over", () => 1)).rejects.toThrow(/the limit was over/);
  await expect(by(Date.now() + 300, "never", () => { throw new Error("why not"); }, 50)).rejects.toThrow(/why not/);
  expect(await by(Date.now() + 300, "now", () => 5)).toBe(5);
});

test("handing in: 502 and 503 are sent again, unchanged and with their key; anything else isn't", async () => {
  const came: string[] = [];
  let answers: [number, object][] = [];
  const server = createServer((request, response) => {
    let body = "";
    request.on("data", (d) => (body += d)).on("end", () => {
      came.push(`${request.headers["idempotency-key"]} ${request.headers.authorization} ${body}`);
      const [status, json] = answers.shift() ?? [202, { accepted: 1, acceptedAt: "2026-12-30T14:07:42.500Z" }];
      response.writeHead(status, { "Content-Type": "application/json" }).end(JSON.stringify(json));
    });
  });
  const { port } = new URL(BASE_URL); // checks/playwright.config.ts chose it
  await new Promise<void>((ok) => server.listen(Number(port), "127.0.0.1", ok));
  try {
    const loan = [{ titleId: "a", at: NOW }];
    answers = [[503, { code: "not-recorded" }], [502, { code: "upstream-unavailable" }]];
    const receipt = await new Desk("qa-1").handIn(loan);
    expect(receipt.tries.map((t) => t.status)).toEqual([503, 502, 202]);
    expect([new Set(came).size, came.length]).toEqual([1, 3]);
    answers = [[422, { code: "too-old" }]];
    await expect(new Desk("qa-1").handIn(loan)).rejects.toThrow(/422 too-old/);
    answers = [[202, { accepted: 2, acceptedAt: "2026-12-30T14:07:42.500Z" }]];
    await expect(new Desk("qa-1").handIn(loan), "a 202 for something else").rejects.toThrow(/a 202 for 1 loans was expected/);
  } finally {
    server.close();
  }
});
