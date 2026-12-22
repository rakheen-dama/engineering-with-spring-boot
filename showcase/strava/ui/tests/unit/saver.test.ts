import assert from "node:assert/strict";
import { mock, test, type TestContext } from "node:test";
import { Recording } from "../../src/recorder/recording.ts";
import { Saver, type Saved } from "../../src/recorder/saver.ts";
import type { Refusal } from "../../src/recorder/types.ts";
import { contract, Server, settle } from "./support.ts";

const T0 = Date.parse("2026-12-01T07:00:00.000Z");

function finished(athlete: string, points: number, start = T0) {
  const r = Recording.start(athlete, "RUN", false, start);
  for (let i = 0; i < points; i++) r.take({ lat: 54 + i * 1e-5, lon: -3, at: start + i * 2000 });
  r.press("COMPLETE", start + points * 2000);
  return r;
}

function setUp(t: TestContext, ...recordings: Recording[]) {
  mock.timers.enable({ apis: ["setTimeout"] });
  t.after(() => mock.timers.reset());
  const server = new Server();
  const saved: Saved[] = [];
  const refused: [string, Refusal][] = [];
  const seen: string[] = [];
  const saver: Saver = new Saver({
    send: server.send, random: () => 1,
    load: async (id) => recordings.find((r) => r.activityId === id)!,
    refused: async (id, refusal) => void refused.push([id, refusal]),
    saved: async (s) => void saved.push(s),
    changed: () => seen.push(saver.list.map((i) => i.status).join()),
  });
  const pass = async (ms: number) => {
    mock.timers.tick(ms);
    await settle();
  };
  return { server, saver, saved, refused, seen, pass };
}

test("2,500 points go in three chunks, then it is completed", async (t) => {
  const r = finished("ada", 2500);
  const { server, saver, saved } = setUp(t, r);
  saver.add(r);
  await settle();
  const base = `/api/athletes/ada/activities/${r.activityId}`;
  assert.deepEqual(server.asked.map((a) => [a.path, a.body.at?.length ?? a.body.points]), [[`${base}/points/0`, 1000], [`${base}/points/1000`, 1000], [`${base}/points/2000`, 500], [base, 2500]]);
  assert.deepEqual(server.asked[3].body.states, r.states);
  assert.equal(saved[0].requests, 4);
  assert.deepEqual(saver.list, []);
});

test("a run without a point is completed at once", async (t) => {
  const r = finished("ada", 0);
  const { server, saver, saved } = setUp(t, r);
  saver.add(r);
  await settle();
  assert.equal(server.asked.length, 1);
  assert.equal(saved.length, 1);
});

test("the answers of every request get lost once: each is repeated after its pause, and saved once", async (t) => {
  const r = finished("ada", 5);
  const { server, saver, saved, pass } = setUp(t, r);
  const lost = new Set<string>();
  server.instead = ({ path }) => (lost.has(path) ? undefined : (lost.add(path), "lost"));
  saver.add(r);
  await settle();
  assert.equal(saver.list[0].status, "waiting");
  await pass(500);
  assert.equal(server.asked.length, 3);
  await pass(500);
  assert.equal(server.asked.length, 4);
  assert.equal(saved.length, 1);
  assert.equal(server.complete.size, 1);
});

test("no network: four tries, then every 5 s; and at once when it is back", async (t) => {
  const r = finished("ada", 5);
  const { server, saver, saved, seen, pass } = setUp(t, r);
  server.instead = () => ({ status: 0, json: null });
  saver.add(r);
  await settle();
  for (const [ms, requests] of [[499, 1], [1, 2], [1000, 3], [2000, 4], [4999, 4], [1, 5]]) {
    await pass(ms);
    assert.equal(server.asked.length, requests);
  }
  // The figures, once read, are a change too; the status goes from one to the other once.
  assert.equal(seen.filter((s, i) => s !== seen[i - 1]).join(" "), "saving waiting", "no flicker between the two");
  server.instead = null;
  saver.wake();
  await settle();
  assert.equal(saved.length, 1);
});

test("the server misses points: from the one it names; after four more rounds it waits", async (t) => {
  const r = finished("ada", 2500);
  const { server, saver, saved, pass } = setUp(t, r);
  let rounds = 0;
  server.instead = ({ path }) => (path.includes("/points/") ? undefined : ++rounds <= 5 ? { status: 409, json: { code: "points-missing", missingFrom: 1000 } } : undefined);
  saver.add(r);
  await settle();
  assert.equal(rounds, 5);
  assert.deepEqual(server.asked.filter((a) => a.path.includes("/points/")).map((a) => Number(a.path.split("/").at(-1))), [0, 1000, 2000, ...Array(4).fill([1000, 2000]).flat()]);
  assert.equal(saver.list[0].status, "waiting");
  await pass(5000);
  assert.equal(saved.length, 1);
});

test("a refusal stops this recording for good and keeps it; others go on", async (t) => {
  const bad = finished("ada", 5);
  const good = finished("ben", 5, T0 + 1000);
  const { server, saver, saved, refused, pass } = setUp(t, bad, good);
  const problem = { title: "Bad Request", status: 400, detail: "Something in the request is not right.", code: "invalid-request", errors: [{ field: "points.at[0]", message: "is in the future" }] };
  server.instead = ({ as }) => (as === "ada" ? { status: 400, json: problem } : undefined);
  saver.add(bad);
  saver.add(good);
  await settle();
  await pass(60_000);
  saver.wake();
  await settle();
  assert.equal(server.asked.filter((a) => a.as === "ada").length, 1);
  assert.deepEqual(refused, [[bad.activityId, problem]]);
  assert.deepEqual(saver.list.map((i) => [i.activityId, i.status, i.refusal?.detail]), [[bad.activityId, "refused", problem.detail]]);
  assert.deepEqual(saved.map((s) => s.athleteId), ["ben"]);
});

test("every refusal of Fellmark's stops it; a 4xx without a code is somebody else's, and it is tried again", async (t) => {
  for (const c of contract("vectors/saving.json").answers.cases.filter((c: { status: number }) => c.status >= 400 && c.status < 500 && c.status !== 409)) {
    const r = finished("ada", 1);
    const { server, saver, saved, refused, pass } = setUp(t, r);
    server.instead = () => ({ status: c.status, json: c.code ? { code: c.code, detail: "No." } : null });
    saver.add(r);
    await settle();
    const name = `${c.status} ${c.code}`;
    assert.deepEqual([refused.length, saver.list[0].status], c.then === "stop" ? [1, "refused"] : [0, "waiting"], name);
    server.instead = null;
    for (const ms of [500, 5000]) await pass(ms);
    assert.equal(saved.length, c.then === "stop" ? 0 : 1, name);
    mock.timers.reset();
  }
});

test("a 200 that isn't this activity (a hotel's sign-in page) doesn't cost the copy", async (t) => {
  for (const json of [null, {}, { activityId: "another", state: "COMPLETE" }]) {
    const r = finished("ada", 1);
    const { server, saver, saved, pass } = setUp(t, r);
    server.instead = () => ({ status: 200, json });
    saver.add(r);
    await settle();
    for (const ms of [500, 1000, 2000]) await pass(ms);
    assert.equal(saved.length, 0);
    assert.equal(saver.list[0].status, "waiting");
    server.instead = null;
    await pass(5000);
    // The points went to the hotel: the server says so, and gets them.
    assert.equal(saved.length, 1);
    mock.timers.reset();
  }
});

test("deleted since: the phone may forget its copy, and knows why", async (t) => {
  const r = finished("ada", 1);
  const { server, saver, saved } = setUp(t, r);
  server.complete.set(`ada/${r.activityId}`, { activityId: r.activityId, state: "DELETED", type: "RUN", distanceMeters: 0, facts: [] });
  saver.add(r);
  await settle();
  assert.equal(saved[0].deleted, true);
});

test("no network: rides that wait their turn say so; only the one being sent is being saved, and only while answers come", async (t) => {
  const rides = [0, 1, 2].map((i) => finished("ada", 5, T0 + i * 60_000));
  const { server, saver, saved, pass } = setUp(t, ...rides);
  server.instead = () => ({ status: 0, json: null });
  const says = () => saver.list.map((i) => (i.queued ? "queued" : i.status)).join();
  saver.add(rides[0]);
  await settle();
  saver.add(rides[1]);
  saver.add(rides[2]);
  await settle();
  assert.equal(says(), "waiting,waiting,waiting", "nothing can be sent: every one waits for signal");
  for (let ms = 0; ms < 20_000; ms += 250) {
    await pass(250);
    assert.equal(says(), "waiting,waiting,waiting", `after ${ms + 250} ms`);
  }
  // The signal is back: what the list says at each request.
  const seenThen: string[] = [];
  server.instead = () => void seenThen.push(says());
  saver.wake();
  await settle();
  assert.deepEqual(seenThen.slice(0, 2), ["waiting,waiting,waiting", "saving,queued,queued"], "being saved once an answer came, the others wait their turn");
  assert.ok(seenThen.every((s) => s.split(",").filter((x) => x === "saving").length <= 1), seenThen.join(" | "));
  assert.equal(saved.length, 3);
});

test("a waiting ride shows its distance and moving time: from the recorder, or once it is read", async (t) => {
  const given = finished("ada", 5);
  const read = finished("ada", 8, T0 + 60_000);
  const { server, saver } = setUp(t, given, read);
  server.instead = () => ({ status: 0, json: null });
  saver.add({ activityId: given.activityId, athleteId: "ada", type: "RUN", measured: given.figures(0) });
  saver.add({ activityId: read.activityId, athleteId: "ada", type: "RUN" });
  assert.deepEqual(saver.list[0].figures, { distanceMeters: given.figures(0).distanceMeters, movingSeconds: 10 });
  assert.equal(saver.list[1].figures, null, "not read yet");
  await settle();
  for (let i = 0; i < 8 && !saver.list[1].figures; i++) await (mock.timers.tick(1000), settle());
  assert.deepEqual(saver.list[1].figures, { distanceMeters: read.figures(0).distanceMeters, movingSeconds: 16 });
});
