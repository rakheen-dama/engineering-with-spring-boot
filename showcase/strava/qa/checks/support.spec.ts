import { readFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { askedAgainAfterReset, madeUp, uuid7 } from "../support/api";
import { boardsOf, expected, goneAgain, judge, untold, wrong, type Asked, type Effort } from "../support/boards";
import { columns, Course, figures, metresBetween, outlineOf, points, type Point } from "../support/geo";
import { asPoll, longestStill, movedAfter, notOnce, notYet } from "../support/live";
import { compare, goneOn, lost, lostInCrash, Rider, type Fed } from "../support/rider";
import { cameBack, container, SERVICES, shardOf, unwell, type Container } from "../support/stack";
import { by } from "../support/wait";

// What the checks of the journeys are made of: that each says yes to what is right and no to what isn't.

const vector = (name: string) => JSON.parse(readFileSync(new URL(`../../contracts/vectors/${name}.json`, import.meta.url), "utf8"));
const T = Date.parse("2026-12-01T07:00:00Z");

test("figures are the contract's", () => {
  const { cases } = vector("figures");
  expect(cases.length).toBeGreaterThan(3);
  for (const c of cases) expect(figures(points(c.points), c.states, c.until), c.name).toEqual(c.expected);
});

test("outlines are the contract's", () => {
  for (const { points: n, picked } of vector("outline").cases) expect(outlineOf(Array.from({ length: n }, (_, i) => i)), `${n} points`).toEqual(picked);
});

test("containers: one that is missing, down, unhealthy, or came back by itself", () => {
  const all: Container[] = [...SERVICES, "storage-setup"].map((s) => ({ name: container(s), status: s === "storage-setup" ? "exited" : "running", health: s === "kafka" ? "healthy" : "", restarts: 0, startedAt: "a", exit: 0 }));
  const kafka = all.findIndex((c) => c.name === container("kafka"));
  const but = (change: Partial<Container>, i = kafka) => all.with(i, { ...all[i], ...change });
  expect(unwell(all)).toEqual([]);
  expect(unwell([])).toHaveLength(SERVICES.length);
  expect(unwell(all.toSpliced(kafka, 1))).toEqual([`${container("kafka")} isn't there`]);
  for (const change of [{ status: "exited", exit: 137 }, { health: "unhealthy" }, { health: "starting" }, { status: "paused" }]) expect(unwell(but(change)), JSON.stringify(change)).toHaveLength(1);
  expect(unwell(but({ exit: 1 }, all.length - 1)), "storage-setup failed").toHaveLength(1);
  expect(cameBack(all, all)).toEqual([]);
  expect(cameBack(all, but({ restarts: 1, startedAt: "b" }))[0]).toContain("crashed and came back");
  expect(cameBack(all, but({ startedAt: "b" })), "started by hand").toHaveLength(1);
  expect(cameBack(all, all.toSpliced(kafka, 1))[0]).toContain("is gone");
});

test("asked again only after a quick reset, and twice at most", async () => {
  const after = (errors: string[], ms = 0) => async () => {
    if (ms) await new Promise((r) => setTimeout(r, ms));
    const error = errors.shift();
    if (error) throw new Error(error);
    return { status: 413, body: null };
  };
  const reset = "no answer (write ECONNRESET)";
  expect(await askedAgainAfterReset(after([]))).toMatchObject({ status: 413, resets: 0 });
  expect(await askedAgainAfterReset(after([reset, "no answer (write EPIPE)"]))).toMatchObject({ status: 413, resets: 2 });
  await expect(askedAgainAfterReset(after([reset, reset, reset]))).rejects.toThrow("2 resets before it");
  await expect(askedAgainAfterReset(after(["no answer (The operation was aborted)"]))).rejects.toThrow("0 resets before it");
  await expect(askedAgainAfterReset(after([reset], 2100)), "a hang that ends in a reset").rejects.toThrow("0 resets before it");
});

test("a board that was there and is gone again", () => {
  const [day, week] = [{ type: "RIDE", region: "world", window: "day" }, { type: "RIDE", region: "world", window: "week" }] as const;
  const answered = (board: any, at: number, status: number): Asked => ({ board, asked: at, answered: at + 10, answer: { status, body: { code: "being-rebuilt" } } });
  const fine = [answered(day, 0, 503), answered(day, 100, 200), answered(week, 105, 503), answered(week, 200, 200), answered(day, 300, 200)];
  expect(goneAgain(fine)).toEqual([]);
  expect(goneAgain([...fine, answered(day, 400, 503)])).toHaveLength(1);
  expect(goneAgain([...fine, answered(week, 400, 0)]), "no answer at all").toHaveLength(1);
});

test("a course never comes to the same place twice, and a step is as long as it should be", () => {
  const course = new Course(7);
  const places = [course.place, ...Array.from({ length: 1800 }, () => course.go(16))];
  expect(new Set(places.map((p) => `${p.lat},${p.lon}`)).size).toBe(1801);
  for (let i = 1; i < places.length; i++) expect(Math.abs(metresBetween(places[i - 1], places[i]) - 16)).toBeLessThan(0.2);
  expect(new Course(7).go(16), "the same seed, the same way").toEqual(places[1]);
});

test("ids: UUIDv7 with the start in front; athletes' shards as in contracts/README.md", () => {
  const id = uuid7(T);
  expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  expect(parseInt(id.replace("-", "").slice(0, 12), 16)).toBe(T);
  expect(["ada", "ben", "cleo", "dunja", "emil", "farah", "goran", "hana"].map(shardOf)).toEqual([2, 3, 1, 0, 1, 1, 2, 0]);
});

const given = (n: number): Fed[] => {
  const { points } = madeUp({ count: n, end: T + n * 2000, course: new Course(3) });
  return points.map((p) => ({ ...p, told: p.at + 3, part: 0 }));
};
const copyOf = (fed: Fed[]): Point[] => fed.map(({ lat, lon, at }) => ({ lat, lon, at: at + 2 }));

test("a copy is whole, or it is said what is wrong", () => {
  const fed = given(10);
  const copy = copyOf(fed);
  expect(lost(copy, fed)).toBeNull();
  expect(lost(copy.toSpliced(3, 1), fed), "one is lost").toContain("lost #3");
  expect(lost([...copy, { ...copy[9], at: copy[9].at + 2000 }], fed), "one too many").toContain("never given");
  expect(lost(copy.with(5, { ...copy[5], lat: copy[5].lat + 0.000001 }), fed), "11 cm off").toContain("lost #5");
  expect(lost(copy.with(5, { ...copy[5], at: copy[5].at + 900 }), fed), "its time is off").toContain("lost #5");
  expect(lost([copy[1], copy[0], ...copy.slice(2)], fed)).toContain("out of order");
  const twice = [{ ...fed[0] }, { ...fed[0], at: fed[0].at + 2000, told: fed[0].told + 2000 }];
  expect(compare(copyOf(twice).slice(0, 1), twice).missing, "the same place given twice counts twice").toHaveLength(1);
});

test("after a crash: at most the last 5, and none older than 10 s", () => {
  const fed = given(30);
  const copy = copyOf(fed);
  const killed = fed[29].at + 1000;
  expect(lostInCrash(copy, fed, killed)).toBeNull();
  expect(lostInCrash(copy.slice(0, 25), fed, killed), "the last 5 were given within 9 s of it").toBeNull();
  expect(lostInCrash(copy.slice(0, 24), fed, killed)).toContain("not at most 5");
  expect(lostInCrash(copy.slice(0, 25), fed, killed + 1500)).toContain("before the kill");
  expect(lostInCrash(copy.toSpliced(12, 1), fed, killed)).toContain("isn't one of the last");
  expect(lostInCrash([...copy, { lat: 1, lon: 1, at: killed }], fed, killed)).toContain("never given");
});

test("after a crash: all that was found and all that was given since; the last position from before may come back, and nothing else", () => {
  const fed = given(40);
  const copy = copyOf(fed);
  const [before, since, killed] = [fed.slice(0, 30), fed.slice(30), fed[29].at + 500];
  const judged = (points: Point[], found: Point[]) => goneOn(points, found, before, killed, since);
  const found = copy.slice(0, 28); // #28 and #29 went with the tab
  const [last, later] = [copy[29], copy.slice(30)];
  expect(judged([...found, ...later], found)).toBeNull();
  expect(judged([...found, last, ...later], found), "the browser reported it again").toBeNull();
  expect(judged([...copy.slice(0, 30), ...later], copy.slice(0, 30)), "nothing was lost").toBeNull();
  expect(judged([...found, copy[28], ...later], found), "not the one before it").toContain("never given");
  expect(judged([...found, { ...last, at: last.at + 1000 }, ...later], found), "not with another time").toContain("never given");
  expect(judged([...found, last, last, ...later], found), "not twice").toContain("never given");
  expect(judged([...copy.slice(0, 30), last, ...later], copy.slice(0, 30)), "not if it was there").toContain("never given");
  expect(judged([...found.toSpliced(5, 1), ...later], found)).toContain("#5 of what was found");
  expect(judged([...found, last, ...later.slice(1)], found)).toContain("lost #0");
  expect(judged([...found, ...later.slice(0, -1)], found)).toContain("lost #9");
  expect(judged([...copy.slice(0, 24), ...later], copy.slice(0, 24))).toContain("not at most 5");
});

test("the rider: stands still around each button, presses 0.5 to 0.9 s after a position, and counts only the ridden parts", async () => {
  const told: { latitude: number; longitude: number }[] = [];
  const rider = new Rider({ setGeolocation: async (p) => void told.push(p!) });
  await rider.arrive();
  await rider.press("start", async () => {});
  await rider.ride(4);
  await rider.press("pause", async () => {});
  await rider.move(6, 100);
  await rider.press("resume", async () => {});
  await rider.ride(4);
  await rider.press("finish", async () => {});
  expect(told).toHaveLength(8);
  for (const { button, from } of rider.presses) {
    const before = rider.fed.findLast((f) => f.at < from)!;
    const after = rider.fed.find((f) => f.at > from);
    expect(from - before.at, button).toBeGreaterThanOrEqual(500);
    expect(from - before.at, button).toBeLessThanOrEqual(900);
    if (after) expect([after.lat, after.lon], `${button}: the same place before and after`).toEqual([before.lat, before.lon]);
  }
  expect(rider.recorded).toHaveLength(4);
  expect(Math.abs(rider.metres - 32), "two steps of 16 m; the 100 m aren't in it").toBeLessThan(0.5);
  expect(metresBetween(rider.fed[3], rider.fed[5])).toBeGreaterThan(95);
  await expect(rider.press("start", () => new Promise((r) => setTimeout(r, 1500))), "a press that takes too long is the setup's fault").rejects.toThrow("setup: start");
});

test("every seq in exactly one answer", () => {
  const { cases } = vector("live");
  for (const c of cases.filter((c: any) => c.steps.every((s: any) => s.forget === undefined))) {
    const last = c.steps.findLast((s: any) => s.answer)?.answer;
    if (!last?.activityId) continue;
    const answers = c.steps.filter((s: any) => s.answer?.seqs).map((s: any, i: number) => ({ ...asPoll(i, 404, null), activity: s.answer.activityId, seq: s.answer.seqs }));
    if (c.steps.filter((s: any) => s.poll?.since === 0).length === 1) expect(notOnce(answers, last.activityId), c.name).toBeNull();
  }
  const answer = (...seq: number[]) => ({ ...asPoll(0, 404, null), activity: "a", seq });
  expect(notOnce([answer(0, 1), answer(), answer(3, 2)], "a")).toBeNull();
  expect(notOnce([answer(0, 1), answer(1, 2)], "a")).toContain("more than once: 1 (2 times)");
  expect(notOnce([answer(0, 1), answer(3)], "a")).toContain("never came: 2");
  expect(notOnce([], "a"), "silence isn't success").toContain("no point");
  const came = [{ ...answer(0), points: [{ lat: 1, lon: 2, at: 0 }] }];
  expect(notYet([{ lat: 1, lon: 2 }, { lat: 1, lon: 3 }], came)).toEqual([{ lat: 1, lon: 3 }]);
});

test("a marker that stands still, and one that moves", () => {
  const moves = Array.from({ length: 101 }, (_, i) => ({ at: i * 100, lat: i, lon: 0 }));
  expect(movedAfter(moves, 0), "being drawn isn't moving yet").toBe(100);
  expect(movedAfter(moves.slice(0, 1), 0)).toBeNull();
  expect(longestStill(moves, 100, 10_000).ms).toBe(100);
  expect(longestStill(moves.filter((m) => m.at <= 3000 || m.at >= 4200), 100, 10_000)).toEqual({ ms: 1200, at: 3000 });
  expect(longestStill(moves, 100, 12_000), "it stopped before the end").toEqual({ ms: 2000, at: 10_000 });
  expect(longestStill([], 0, 5000).ms, "it never was there").toBe(5000);
});

const effort = (athlete: string, metres: number, day = "2026-12-20", type = "RIDE", country = "GB", activity = `${athlete}-${day}-${metres}`): Effort => ({ athlete, activity, country, type, day, metres });
const rows = [effort("ada", 500), effort("ada", 100, "2026-12-14"), effort("ada", 40, "2026-12-13"), effort("ben", 600), effort("cleo", 500, "2026-12-20", "RIDE", "KE"), effort("ada", 9, "2026-11-21"), effort("ada", 7, "2026-11-20"), effort("ada", 70, "2026-12-20", "RUN")];

test("a board: the last 1, 7, 30 days with today, the furthest first, the later id first", () => {
  const top = (region: string, window: any, type: any = "RIDE") => expected(rows, { type, region, window }, "2026-12-20").map((e) => `${e.rank} ${e.athleteId} ${e.metres}`);
  expect(top("world", "day")).toEqual(["1 ben 600", "2 cleo 500", "3 ada 500"]);
  expect(top("GB", "week")).toEqual(["1 ben 600", "2 ada 600"]);
  expect(top("GB", "month")).toEqual(["1 ada 649", "2 ben 600"]);
  expect(top("GB", "all-time")).toEqual(["1 ada 656", "2 ben 600"]);
  expect(top("world", "day", "RUN")).toEqual(["1 ada 70"]);
  expect(top("NO", "day")).toEqual([]);
  expect(boardsOf()).toHaveLength(40);
});

test("a wrong board is noticed: a part of it, too much, a wrong place, and one that was right a moment ago", () => {
  const board = { type: "RIDE", region: "world", window: "day" } as const;
  const right = expected(rows, board, "2026-12-20");
  const me = right[2];
  expect(wrong({ entries: right, me }, right, "ada")).toBeNull();
  expect(wrong({ entries: right.slice(0, 2), me: null }, right, "ada"), "only a part").toContain("should be");
  expect(wrong({ entries: [], me: null }, right, "ada"), "empty").toContain("is empty");
  expect(wrong({ entries: right.with(2, { ...me, metres: 1000 }), me }, right, "ada"), "counted twice").toContain("ada 1000");
  expect(wrong({ entries: right, me: null }, right, "ada")).toContain("no place");

  const at = Date.parse("2026-12-20T12:00:00Z");
  const asked = (after: number, entries = right, window: any = "day"): Asked => ({ board: { ...board, window }, asked: at + after, answered: at + after + 10, answer: { status: 200, body: { entries, me: entries.find((e) => e.athleteId === "ada") ?? null } } });
  const later = [...rows, effort("ben", 5)];
  const truths = [{ from: at - 60_000, rows }, { from: at + 10_000, rows: later }];
  const then = expected(later, board, "2026-12-20");
  expect(judge([asked(0), asked(10_500), asked(10_500, then), asked(30_000, then)], truths, "ada")).toEqual([]);
  expect(judge([asked(0, right.slice(1))], truths, "ada"), "a part of the board").toHaveLength(1);
  expect(judge([asked(20_000)], truths, "ada"), "what it was 10 s ago").toHaveLength(1);
  expect(judge([asked(0, then)], truths, "ada"), "what it will be in 10 s").toHaveLength(1);
  const week = { entries: expected(rows, { ...board, window: "week" }, "2026-12-20") }.entries;
  expect(judge([asked(15_000, week, "week")], truths, "ada"), "a merged board may be 5 s old").toEqual([]);
  expect(judge([asked(18_000, week, "week")], truths, "ada")).toHaveLength(1);
});

test("what was saved and what is counted", () => {
  expect(untold(rows, [...rows].reverse())).toEqual([]);
  expect(untold(rows, rows.slice(1))[0]).toContain("counted nothing");
  expect(untold(rows.slice(1), rows)[0]).toContain("saved nothing");
  expect(untold(rows, rows.with(0, { ...rows[0], metres: 1000 }))[0]).toContain("counted RIDE 1000 m");
  expect(untold([...rows, rows[0]], rows), "the same one twice").toHaveLength(1);
});

test("waiting ends at its deadline, and an answer that comes after it is none", async () => {
  await expect(by(Date.now() + 200, "the moon is full", () => { throw new Error("cloudy"); }, 50)).rejects.toThrow(/the moon is full \(last error: cloudy\)/);
  expect(await by(Date.now() + 500, "at once", () => "yes")).toBe("yes");
  await expect(by(Date.now() + 100, "a slow yes", () => new Promise<boolean>((r) => setTimeout(() => r(true), 300)))).rejects.toThrow(/after the deadline/);
});

test("columns and points", () => {
  const { points: some } = madeUp({ count: 3 });
  expect(points(columns(some))).toEqual(some);
  expect(() => points({ lat: [1], lon: [1, 2], at: [1, 2] })).toThrow("different lengths");
});
