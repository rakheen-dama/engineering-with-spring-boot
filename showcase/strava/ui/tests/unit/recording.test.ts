import assert from "node:assert/strict";
import { test } from "node:test";
import { ACTIVITY_ID, activityIdAt, startOf } from "../../src/recorder/activityId.ts";
import { thenFor } from "../../src/recorder/answers.ts";
import { figures } from "../../src/recorder/figures.ts";
import { Recording, Unreadable } from "../../src/recorder/recording.ts";
import type { Entry, Points, StateChange, Stored } from "../../src/recorder/types.ts";
import { contract } from "./support.ts";

const T0 = Date.parse("2026-12-01T07:00:00.000Z");
const ada = (now = T0) => Recording.start("ada", "RIDE", false, now);
const at = (s: number, north = s) => ({ lat: 54 + north * 0.0001, lon: -3, at: T0 + s * 1000 });

test("figures: as the vectors have them", () => {
  for (const c of contract("vectors/figures.json").cases)
    assert.deepEqual(figures(c.states, c.points, Date.parse(c.until ?? c.states.at(-1).at)), c.expected, c.name);
});

test("figures kept up point by point are those computed at the end", () => {
  for (const c of contract("vectors/figures.json").cases as { name: string; states: StateChange[]; points: Points; until?: string; expected: object }[]) {
    const recording = new Recording({ activityId: activityIdAt(T0), athleteId: "ada", type: "RIDE", share: false });
    let p = 0;
    const until = (ms: number) => {
      for (; p < c.points.at.length && c.points.at[p] <= ms; p++) recording.take({ lat: c.points.lat[p], lon: c.points.lon[p], at: c.points.at[p] });
    };
    for (const s of c.states) {
      const ms = Date.parse(s.at);
      // A point at the moment of going on came after the button.
      if (s.state === "STARTED") until(ms - 1);
      else until(ms);
      recording.press(s.state, ms);
    }
    until(Infinity);
    assert.deepEqual(recording.figures(Date.parse(c.until ?? c.states.at(-1)!.at)), c.expected, c.name);
  }
});

test("read back from the journal at any moment, it goes on with the same figures", () => {
  const whole = ada();
  const entries: Entry[] = [whole.since(0, 0)];
  const stored: Stored = { activityId: whole.activityId, athleteId: "ada", type: "RIDE", share: false, status: "recording", refusal: null };
  const recovered: Recording[] = [];
  const step = (act: (r: Recording) => void) => {
    const [n, p] = [whole.states.length, whole.points.at.length];
    act(whole);
    recovered.forEach(act); // those that were read back earlier have gone on as well
    entries.push(whole.since(n, p));
    recovered.push(Recording.from(stored, structuredClone(entries)));
    for (const r of recovered) {
      assert.equal(r.state, whole.state);
      assert.deepEqual(r.points, whole.points);
      assert.deepEqual(r.figures(whole.lastAt + 1500), whole.figures(whole.lastAt + 1500));
    }
    assert.deepEqual(whole.figures(whole.lastAt + 1500), figures(whole.states, whole.points, whole.lastAt + 1500));
  };
  for (const s of [0, 2, 4]) step((r) => void r.take(at(s)));
  step((r) => void r.press("PAUSED", T0 + 4000));
  step((r) => void r.take(at(6)));
  step((r) => void r.press("STARTED", T0 + 9000));
  for (const s of [9, 10, 12]) step((r) => void r.take(at(s)));
});

test("a position is rounded, and cut to the millisecond, before anything is computed", () => {
  const r = ada();
  assert.equal(r.take({ lat: 54.12345678, lon: -3.00000049, at: T0 + 2000.7 }), true);
  assert.deepEqual(r.points, { lat: [54.123457], lon: [-3], at: [T0 + 2000] });
});

test("what is dropped: while paused, not later than the last, before the last button, less than a second after", () => {
  const r = ada();
  assert.equal(r.take({ ...at(0), at: T0 - 1 }), false, "from before the start");
  assert.equal(r.take(at(0)), true);
  assert.equal(r.take({ ...at(0), at: T0 + 999 }), false);
  assert.equal(r.take({ ...at(1), at: T0 + 1000 }), true);
  assert.equal(r.take({ ...at(1), at: T0 + 1000 }), false);
  r.press("PAUSED", T0 + 3000);
  assert.equal(r.take(at(4)), false);
  r.press("STARTED", T0 + 5000);
  assert.equal(r.take(at(4)), false, "from before going on");
  assert.equal(r.take(at(5)), true);
  assert.equal(r.take({ lat: NaN, lon: 0, at: T0 + 9000 }), false);
  assert.equal(r.points.at.length, 3);
});

test("buttons do nothing where they mean nothing", () => {
  const r = ada();
  assert.equal(r.press("STARTED", T0 + 1), false);
  assert.equal(r.press("PAUSED", T0 + 2), true);
  assert.equal(r.press("PAUSED", T0 + 3), false);
  assert.equal(r.press("COMPLETE", T0 + 4), true);
  for (const b of ["STARTED", "PAUSED", "COMPLETE"] as const) assert.equal(r.press(b, T0 + 5), false);
  assert.deepEqual(r.states.map((s) => s.state), ["STARTED", "PAUSED", "COMPLETE"]);
});

test("a clock set back by an hour can't turn the order round, and time doesn't run backwards", () => {
  const r = ada();
  r.take(at(10));
  const back = T0 - 3_600_000;
  assert.equal(r.figures(back).movingSeconds, 10);
  assert.equal(r.take({ ...at(12), at: back + 12_000 }), false);
  r.press("PAUSED", back + 13_000);
  r.press("STARTED", back + 14_000);
  r.press("COMPLETE", back + 15_000);
  assert.deepEqual(r.states.map((s) => Date.parse(s.at) - T0), [0, 10_000, 10_000, 10_000]);
  assert.deepEqual(r.figures(back), { distanceMeters: 0, movingSeconds: 10, elapsedSeconds: 10 });
});

test("it is full at 50,000 points, and at 999 state changes: there is room for the end", () => {
  const r = ada();
  for (let i = 0; i < 50_000; i++) r.take({ lat: 0, lon: 0, at: T0 + i * 1000 });
  assert.equal(r.full, true);
  assert.equal(r.take({ lat: 0, lon: 0, at: T0 + 60_000_000 }), false);
  const s = ada();
  for (let i = 1; i < 998; i++) s.press(i % 2 ? "PAUSED" : "STARTED", T0 + i);
  assert.equal(s.full, false);
  s.press("STARTED", T0 + 999);
  assert.equal(s.states.length, 999);
  assert.equal(s.full, true);
  assert.equal(s.press("PAUSED", T0 + 1000), false, "only its end fits");
  assert.equal(s.press("COMPLETE", T0 + 1000), true);
});

test("a journal that makes no sense isn't taken for a recording", () => {
  const good = ada();
  good.take(at(2));
  const stored: Stored = { activityId: good.activityId, athleteId: "ada", type: "RIDE", share: false, status: "recording", refusal: null };
  const entry = good.since(0, 0);
  assert.ok(Recording.from(stored, [entry]));
  const bad: [string, Entry[]][] = [
    ["nothing", []], ["no start", [{ ...entry, states: [] }]], ["uneven columns", [{ ...entry, points: { ...entry.points, lat: [] } }]],
    ["points out of order", [entry, { ...entry, states: [] }]], ["no time", [{ ...entry, states: [{ state: "STARTED", at: "soon" }] }]], ["no columns", [{ ...entry, points: undefined as never }]],
  ];
  for (const [name, entries] of bad) assert.throws(() => Recording.from(stored, entries), Unreadable, name);
  assert.throws(() => Recording.from({ ...stored, status: "finished" }, [entry]), Unreadable, "finished without an end");
});

test("the id is a UUIDv7 of the start", () => {
  const id = activityIdAt(T0);
  assert.match(id, ACTIVITY_ID);
  assert.equal(startOf(id), T0);
  assert.match(activityIdAt(T0, new Uint8Array(10).fill(255)), ACTIVITY_ID);
  assert.ok(activityIdAt(T0) < activityIdAt(T0 + 1));
  assert.notEqual(activityIdAt(T0), activityIdAt(T0));
});

test("answers: as the vectors have them", () => {
  for (const c of contract("vectors/saving.json").answers.cases) assert.equal(thenFor(c.status, c.code), c.then, `${c.status} ${c.code}`);
});
