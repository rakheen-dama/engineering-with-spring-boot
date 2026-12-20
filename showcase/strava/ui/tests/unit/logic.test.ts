import assert from "node:assert/strict";
import { test } from "node:test";
import { Follower, noSignal, type LiveView } from "../../src/follow/follower.ts";
import { DELAY_MS, Playback } from "../../src/follow/playback.ts";
import { activityPath, routeOf } from "../../src/logic/address.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { extended, refreshed } from "../../src/logic/feed.ts";
import { clock, kilometres, speed, spokenTime, when } from "../../src/logic/format.ts";
import { breaksOf, fit, roundMetres, trace } from "../../src/logic/geometry.ts";
import { markOf, visibleName } from "../../src/logic/names.ts";
import { contract } from "./support.ts";

const near = (a: number, b: number, off = 1e-6) => assert.ok(Math.abs(a - b) <= off, `${a} is not ${b}`);

test("playback: as the vectors have it", () => {
  const vectors = contract("vectors/playback.json");
  assert.equal(vectors.delayMs, DELAY_MS);
  for (const c of vectors.cases) {
    const playback = new Playback();
    for (const step of c.steps) {
      if (step.received) {
        playback.receive(step.received.lat, step.received.lon, step.received.at);
        continue;
      }
      const drawn = playback.at(step.at);
      if (step.drawn === null) assert.equal(drawn, null, `${c.name} ${step.at}`);
      else {
        near(drawn!.lat, step.drawn.lat);
        near(drawn!.lon, step.drawn.lon);
      }
    }
  }
  for (const c of vectors.signal.cases) {
    assert.equal(noSignal(c.silentMs, "RECORDING"), c.noSignal);
    assert.equal(noSignal(c.silentMs, "FINISHED"), false);
  }
});

test("the line behind the marker has every point that was passed, also one that came late", () => {
  const p = new Playback();
  p.receive([1, 3, 5], [0, 0, 0], [1000, 3000, 5000]);
  p.at(13_500);
  p.receive([2, 4], [0, 0], [2000, 4000]);
  assert.deepEqual(p.behind.map((b) => b.lat), [1, 2, 3]);
  near(p.at(13_600)!.lat, 3.6);
  assert.deepEqual(p.behind.map((b) => b.lat), [1, 2, 3]);
  near(p.at(14_500)!.lat, 4.5);
  assert.deepEqual(p.behind.map((b) => b.lat), [1, 2, 3, 4]);
});

test("following: the cursor goes back as it came; another activity begins anew; a withdrawn friendship leaves nothing on the screen", () => {
  let ticks = 0;
  const f = new Follower(() => ticks);
  const view = (activityId: string, at: number[], next: number, over: Partial<LiveView> = {}): LiveView => ({
    activityId, type: "RIDE", state: "RECORDING", distanceMeters: 1, movingSeconds: 1, points: { seq: at.map((_, i) => i), lat: at.map((a) => a / 1e6), lon: at.map(() => 0), at }, next, heardAt: new Date(20_000).toISOString(), serverTime: new Date(20_000).toISOString(), ...over,
  });
  assert.equal(f.path("ada"), "/api/athletes/ada/live");
  f.answered(view("a", [10_000, 12_000], 7));
  assert.equal(f.path("ada"), "/api/athletes/ada/live?activity=a&since=7");
  near(f.place()!.lat, 0.01);
  ticks += 1000;
  near(f.place()!.lat, 0.011);
  f.failed(new ApiError(503, "", "", null));
  assert.equal(f.state, "unavailable");
  assert.ok(f.place(), "what is on the screen stays");
  assert.equal(f.path("ada"), "/api/athletes/ada/live?activity=a&since=7");
  f.answered(view("a", [], 7, { serverTime: new Date(30_001).toISOString() }));
  assert.equal(f.state, "no-signal");
  f.answered(view("b", [30_000], 9, { state: "PAUSED" }));
  assert.equal(f.state, "PAUSED");
  assert.equal(f.playback.size, 1);
  f.failed(new ApiError(404, "", "", null));
  assert.equal(f.state, "not-out");
  assert.equal(f.place(), null);
  assert.equal(f.path("ada"), "/api/athletes/ada/live");
});

test("a route fits its sheet, with metres the same size in both directions", () => {
  const line = { lat: [60, 60.01, 60], lon: [10, 10, 10.02] };
  const sheet = fit(line, 300, 200, 20)!;
  for (let i = 0; i < 3; i++) {
    const [x, y] = [sheet.x(line.lon[i]), sheet.y(line.lat[i])];
    assert.ok(x >= 19.9 && x <= 280.1 && y >= 19.9 && y <= 180.1, `${x} ${y}`);
  }
  // 0.02 degrees of longitude at 60 north are as long as 0.01 of latitude
  near(sheet.x(10.02) - sheet.x(10), sheet.y(60) - sheet.y(60.01), 0.1);
  const still = fit({ lat: [60], lon: [10] }, 300, 200, 20)!;
  near(still.x(10), 150);
  near(still.y(60), 100);
  assert.equal(fit({ lat: [], lon: [] }, 300, 200, 20), null);
  const dateLine = fit({ lat: [0, 0], lon: [179.999, -179.999] }, 300, 200, 20)!;
  assert.ok(dateLine.metresPerPixel < 2);
  near(dateLine.x(-179.999) - dateLine.x(179.999), 222 / dateLine.metresPerPixel, 1);
});

test("50,000 points are drawn as what can be seen of them, every part from its first point to its last", () => {
  const n = 50_000;
  const line = { lat: Array.from({ length: n }, (_, i) => Math.sin(i / 5000)), lon: Array.from({ length: n }, (_, i) => Math.cos(i / 5000)) };
  const strokes: [string, number, number][] = [];
  const to = { moveTo: (x: number, y: number) => void strokes.push(["m", x, y]), lineTo: (x: number, y: number) => void strokes.push(["l", x, y]) };
  const sheet = fit(line, 400, 400, 10)!;
  const drawn = trace(line, [25_000], sheet, to);
  assert.ok(drawn > 500 && drawn < 8_000, String(drawn));
  assert.deepEqual(strokes.filter(([s]) => s === "m").map(([, x]) => x), [sheet.x(line.lon[0]), sheet.x(line.lon[25_000])]);
  assert.equal(strokes.at(-1)![1], sheet.x(line.lon[n - 1]));
});

test("the route is cut where it was paused", () => {
  const { states, points } = contract("examples/recording-file.json");
  assert.deepEqual(breaksOf(points.at, states), [21]);
  assert.deepEqual(breaksOf([], states), []);
});

test("the scale is a round number", () => {
  assert.equal(roundMetres(1, 99), 50);
  assert.equal(roundMetres(1, 100), 100);
  assert.equal(roundMetres(3, 80), 200);
});

test("the feed's newest page again, with older ones on the screen", () => {
  const item = (n: number) => ({ activityId: String(n).padStart(3, "0"), endedAt: new Date(n * 1000).toISOString(), athlete: { athleteId: "ada" } });
  const items = (...n: number[]) => n.map(item);
  const ids = (p: { items: { activityId: string }[] }) => p.items.map((i) => Number(i.activityId));
  const two = extended({ items: items(9, 8, 7), next: "a" }, { items: items(7, 6, 5), next: "b" });
  assert.deepEqual([ids(two), two.next], [[9, 8, 7, 6, 5], "b"]);
  const newer = refreshed(two, { items: items(10, 9, 8), next: "c" });
  assert.deepEqual([ids(newer), newer.next], [[10, 9, 8, 7, 6, 5], "b"]);
  assert.deepEqual(ids(refreshed(two, { items: items(9, 7, 6), next: "c" })), [9, 7, 6, 5], "8 was deleted");
  const gap = refreshed(two, { items: items(30, 29, 28), next: "d" });
  assert.deepEqual([ids(gap), gap.next], [[30, 29, 28], "d"]);
  assert.deepEqual(ids(refreshed(two, { items: items(9), next: null })), [9], "all there is");
});

test("addresses", () => {
  const id = "01a23067-3580-7000-8000-00000000a0da";
  assert.deepEqual(routeOf("/"), { screen: "record" });
  assert.deepEqual(routeOf("/boards/"), { screen: "boards" });
  assert.deepEqual(routeOf("/follow/ada"), { screen: "follow", athleteId: "ada" });
  assert.deepEqual(routeOf(activityPath("ada", id)), { screen: "activity", athleteId: "ada", activityId: id });
  for (const no of ["/follow", "/follow/Ada", "/follow/..%2f", "/activities/ada", `/activities/ada/${id}/route`, "/feed/ada", "/nothing"]) assert.deepEqual(routeOf(no), { screen: "nowhere" }, no);
});

test("figures in words", () => {
  assert.equal(clock(3723), "1:02:03");
  assert.equal(clock(59), "0:59");
  assert.equal(spokenTime(3661), "1 hour 1 minute 1 second");
  assert.equal(kilometres(9_999), "9.99");
  assert.equal(kilometres(123_456), "123.4");
  assert.deepEqual(speed("RIDE", 8000, 1000), { value: "28.8", unit: "km/h" });
  assert.deepEqual(speed("RUN", 3000, 1000), { value: "5:33", unit: "min/km" });
  assert.equal(speed("RUN", 10, 1000), null);
  const now = new Date(2026, 11, 20, 12).getTime();
  assert.match(when(new Date(2026, 11, 20, 9).toISOString(), now), /^Today /);
  assert.match(when(new Date(2026, 11, 19, 23).toISOString(), now), /^Yesterday /);
  assert.match(when(new Date(2026, 11, 2, 9).toISOString(), now), /2/);
});

test("names of other people", () => {
  assert.equal(visibleName({ athleteId: "zed", name: "\u200b\u202e" }), "zed");
  assert.equal(visibleName({ athleteId: "zed", name: "Žofie" }), "Žofie");
  assert.deepEqual(markOf("ada"), markOf("ada"));
  const marks = ["ada", "ben", "cleo", "dunja", "emil", "farah", "goran", "hana"].map((id) => Object.values(markOf(id)).join());
  assert.equal(new Set(marks).size, 8, marks.join(" "));
});
