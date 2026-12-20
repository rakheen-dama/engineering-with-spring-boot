import assert from "node:assert/strict";
import { mock, test, type TestContext } from "node:test";
import type { NoPosition, Watch } from "../../src/recorder/positions.ts";
import { course, geolocation, simulated } from "../../src/recorder/positions.ts";
import { Recorder } from "../../src/recorder/recorder.ts";
import type { Position } from "../../src/recorder/types.ts";
import { MemoryJournal, Server, settle } from "./support.ts";

const T0 = Date.parse("2026-12-01T07:00:00.000Z");

/** A phone: its journal and the network outlive a page. `page()` opens the app; the page before it is gone, as if killed. */
function phone(t: TestContext) {
  mock.timers.reset();
  mock.timers.enable({ apis: ["setTimeout", "setInterval"] });
  t.after(() => mock.timers.reset());
  const journal = new MemoryJournal();
  const server = new Server();
  const clock = { ticks: 0, offset: T0 };
  let feed: (p: Position) => void = () => {};
  let trouble: (why: NoPosition) => void = () => {};
  const watch: Watch = (position, no) => {
    feed = position;
    trouble = no;
    return { stop: () => void (feed = () => {}), moving() {} };
  };
  let n = 0;
  const self = {
    journal, server, clock, recorder: null as unknown as Recorder,
    now: () => clock.offset + clock.ticks,
    async page(lock: (mine: () => void, elsewhere: () => void) => void = (mine) => mine()) {
      mock.timers.reset();
      mock.timers.enable({ apis: ["setTimeout", "setInterval"] });
      self.recorder = new Recorder({ journal, send: server.send, lock, watch: () => watch, now: self.now, ticks: () => clock.ticks, random: () => 1 });
      self.recorder.open();
      await settle();
      return self.recorder;
    },
    async pass(ms: number) {
      clock.ticks += ms;
      mock.timers.tick(ms);
      await settle();
    },
    /** A position every 2 s. */
    async ride(seconds: number) {
      for (let s = 0; s < seconds; s += 2) {
        await self.pass(2000);
        feed({ lat: 54 + ++n * 1e-4, lon: -3, at: self.now() });
        await settle();
      }
    },
    feed: async (p: Position) => {
      feed(p);
      await settle();
    },
    trouble: (why: NoPosition) => trouble(why),
    offline: () => void (server.instead = () => ({ status: 0, json: null })),
    live: () => server.asked.filter((a) => a.path.endsWith("/live")),
  };
  return self;
}

test("the journal is written with the first point that comes 8 s after the last write, and at each button", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  assert.equal(p.journal.log.length, 1);
  const id = r.snapshot.recording!.activityId;
  const written: number[] = [];
  for (let i = 0; i < 10; i++) {
    await p.ride(2);
    written.push(p.journal.points(id).length);
  }
  assert.deepEqual(written, [0, 0, 0, 4, 4, 4, 4, 8, 8, 8]);
  r.pause();
  await settle();
  assert.equal(p.journal.points(id).length, 10);
  assert.deepEqual(p.journal.log.at(-1)!.states.map((s) => s.state), ["PAUSED"]);
});

test("killed at any moment, it goes on in the state it had, and misses nothing older than 10 s", async (t) => {
  for (let moment = 1; moment <= 24; moment++) {
    const p = phone(t);
    await (await p.page()).start("ada", "RIDE", false);
    await p.ride(moment * 2);
    const before = p.recorder.snapshot.recording!;
    const killedAt = p.now();
    const r = await p.page();
    const after = r.snapshot.recording!;
    assert.equal(after.activityId, before.activityId);
    assert.equal(after.state, "RECORDING");
    assert.deepEqual(after.points.at, before.points.at.slice(0, after.points.at.length));
    for (const at of before.points.at.slice(after.points.at.length)) assert.ok(killedAt - at < 10_000, `after ${moment * 2} s: one of ${killedAt - at} ms ago is missing`);
    await p.ride(4);
    r.pause();
    await settle();
    assert.equal((await p.page()).snapshot.recording!.state, "PAUSED");
  }
});

test("nothing has started if the start can't be written", async (t) => {
  const p = phone(t);
  const r = await p.page();
  p.journal.broken = true;
  assert.equal(await r.start("ada", "RUN", true), false);
  assert.equal(r.snapshot.recording, null);
  assert.equal(p.server.asked.length, 0);
  p.journal.broken = false;
  assert.equal(await r.start("ada", "RUN", true), true);
});

test("a write that fails is said, and made up for: nothing is lost, and nothing is written twice", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(8);
  p.journal.broken = true;
  await p.ride(8);
  assert.equal(r.snapshot.notWritten, true);
  r.pause();
  await settle();
  r.resume();
  await settle();
  p.journal.broken = false;
  await p.pass(5000);
  assert.equal(r.snapshot.notWritten, false);
  const id = r.snapshot.recording!.activityId;
  assert.deepEqual(p.journal.points(id), r.snapshot.recording!.points.at);
  assert.deepEqual(p.journal.log.flatMap((e) => e.states.map((s) => s.state)), ["STARTED", "PAUSED", "STARTED"]);
});

test("finishing without a network keeps it on the phone, across pages; then it is saved and the journal is empty", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(10);
  p.offline();
  r.finish();
  await settle();
  assert.equal(r.snapshot.recording, null);
  assert.equal(r.snapshot.onPhone[0].status, "waiting");
  const again = await p.page();
  assert.equal(again.snapshot.onPhone.length, 1);
  p.server.instead = null;
  again.wake();
  await settle();
  assert.equal(p.server.complete.size, 1);
  assert.equal(p.server.asked.at(-1)!.body.points, 5);
  assert.deepEqual([p.journal.rows.size, p.journal.log.length], [0, 0]);
  assert.equal(again.snapshot.saved!.points, 5);
});

test("killed between the server's answer and forgetting the copy: the next page saves it again, and it counts once", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(4);
  p.journal.forget = () => new Promise(() => {}); // never: the page dies here
  r.finish();
  await settle();
  assert.equal(p.server.complete.size, 1);
  assert.equal(p.journal.rows.size, 1);
  p.journal.forget = async (id) => void (p.journal.rows.delete(id), (p.journal.log = []));
  await p.page();
  assert.equal(p.server.complete.size, 1);
  assert.equal(p.journal.rows.size, 0);
});

test("a ride is saved as its athlete's, whoever else starts the next one", async (t) => {
  const p = phone(t);
  const r = await p.page();
  p.offline();
  await r.start("ada", "RIDE", false);
  r.finish();
  await settle();
  await r.start("ben", "RUN", true);
  p.server.instead = null;
  p.server.asked = [];
  r.wake();
  await settle();
  const save = p.server.asked.find((a) => a.method === "PUT")!;
  assert.equal(save.as, "ada");
  assert.match(save.path, /^\/api\/athletes\/ada\//);
  assert.equal(r.snapshot.recording!.athleteId, "ben");
});

test("another tab has the recorder: nothing is read, started or saved here until that tab is gone", async (t) => {
  const p = phone(t);
  await (await p.page()).start("ada", "RIDE", false);
  let mine = () => {};
  const other = await p.page((now, elsewhere) => {
    mine = now;
    elsewhere();
  });
  assert.equal(other.snapshot.phase, "elsewhere");
  assert.equal(await other.start("ben", "RUN", false), true);
  assert.equal(other.snapshot.recording, null);
  assert.equal(p.journal.rows.size, 1);
  mine();
  await settle();
  assert.equal(other.snapshot.phase, "ready");
  assert.equal(other.snapshot.recording!.athleteId, "ada");
});

test("start pressed twice starts one", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await Promise.all([r.start("ada", "RIDE", false), r.start("ada", "RIDE", false)]);
  assert.equal(p.journal.rows.size, 1);
});

test("a position error is passing", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  p.trouble("none");
  await p.ride(2);
  assert.equal(r.snapshot.noPosition, null);
  assert.equal(r.snapshot.recording!.points.at.length, 1);
});

test("an unreadable journal is put aside, not deleted, and doesn't stand in the way", async (t) => {
  const p = phone(t);
  await (await p.page()).start("ada", "RIDE", false);
  await p.ride(10);
  p.journal.log[0].states = [];
  const r = await p.page();
  assert.equal(r.snapshot.phase, "ready");
  assert.equal(r.snapshot.recording, null);
  assert.equal(r.snapshot.onPhone[0].status, "refused");
  assert.equal(p.server.asked.length, 0);
  const file = (await r.file(r.snapshot.onPhone[0].activityId)) as { points: { at: number[] } };
  assert.equal(file.points.at.length, 4);
  assert.equal(await r.start("ada", "RIDE", false), true);
});

test("a full recording ends by itself and is saved", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RUN", false);
  for (let i = 0; i < 499; i++) {
    r.pause();
    r.resume();
  }
  await settle();
  assert.equal(r.snapshot.recording, null, "it has ended, without a reload");
  assert.equal(r.snapshot.wasFull, true);
  assert.equal(p.server.asked.at(-1)!.body.states.length, 1000);
  r.pause();
  assert.equal(p.server.complete.size, 1);
});

test("the journal is full from the middle of a ride: it is saved from memory, whole, and the next one can start", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(20);
  p.journal.broken = true;
  await p.ride(20);
  assert.equal(r.snapshot.notWritten, true, "said while it is recorded");
  r.finish();
  await settle();
  assert.equal(p.server.asked.at(-1)!.body.points, 20);
  assert.equal(p.server.complete.size, 1);
  assert.equal(r.snapshot.saved?.points, 20);
  assert.deepEqual([r.snapshot.recording, r.snapshot.busy, r.snapshot.onPhone.length], [null, false, 0]);
  p.journal.broken = false;
  await p.pass(5000);
  assert.deepEqual([p.journal.rows.size, p.journal.log.length], [0, 0], "and what the journal had of it goes as well");
  assert.equal(await r.start("ada", "RIDE", false), true);
  assert.ok(r.snapshot.recording);
});

test("no journal and no network: it stays in memory, can be had as a file, and is written down as soon as that works", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  p.journal.broken = true;
  await p.ride(20);
  p.offline();
  r.finish();
  await settle();
  const [item] = r.snapshot.onPhone;
  assert.deepEqual([item.status, item.onlyHere], ["waiting", true]);
  assert.equal(((await r.file(item.activityId)) as { points: { at: number[] } }).points.at.length, 10);
  p.journal.broken = false;
  await p.pass(5000);
  assert.equal(r.snapshot.onPhone[0].onlyHere, false);
  assert.equal(p.journal.points(item.activityId).length, 10);
  const again = await p.page();
  assert.deepEqual(again.snapshot.onPhone.map((i) => i.activityId), [item.activityId]);
});

test("the site's data is cleared in the middle of a ride: all of it is written down again", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(20);
  p.journal.clear();
  await p.ride(10);
  assert.equal(r.snapshot.notWritten, false);
  const { activityId } = r.snapshot.recording!;
  const kept = p.journal.points(activityId);
  assert.ok(kept.length >= 11, String(kept.length));
  p.journal.clear();
  r.finish();
  await settle();
  assert.equal(p.server.asked.at(-1)!.body.points, 15);
  assert.deepEqual([p.journal.rows.size, p.journal.log.length], [0, 0]);
});

test("the site's data is cleared while a finished ride waits for a signal: the page still has it", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(10);
  p.offline();
  r.finish();
  await settle();
  for (const ms of [500, 1000, 2000]) await p.pass(ms); // the first round is over: the next one asks for the ride again
  p.journal.clear();
  p.server.instead = null;
  r.wake();
  await settle();
  assert.equal(p.server.asked.at(-1)!.body.points, 5);
  assert.equal(r.snapshot.saved?.points, 5);
});

test("refused while the journal is broken: kept in memory, as a file, and written down as refused once that works", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  p.journal.broken = true;
  await p.ride(4);
  p.server.instead = () => ({ status: 400, json: { code: "invalid-request", detail: "No." } });
  r.finish();
  await settle();
  const [item] = r.snapshot.onPhone;
  assert.equal(item.status, "refused");
  assert.equal(((await r.file(item.activityId)) as { points: { at: number[] } }).points.at.length, 2);
  p.journal.broken = false;
  await p.pass(5000);
  assert.deepEqual([p.journal.rows.get(item.activityId)?.status, p.journal.rows.get(item.activityId)?.refusal?.detail], ["refused", "No."]);
  assert.equal(p.journal.points(item.activityId).length, 2);
});

test("a journal that stays broken is tried every 5 s, however often the page is looked at meanwhile", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(2);
  p.journal.broken = true;
  r.pause();
  await settle();
  for (let i = 0; i < 50; i++) {
    r.wake();
    await settle();
  }
  const before = p.journal.attempts;
  for (let i = 0; i < 12; i++) await p.pass(5000);
  assert.equal(p.journal.attempts - before, 12);
});

test("no point taken for 15 s while recording: it says so, whatever the reason, until one is taken", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(2);
  await p.pass(14_000);
  assert.equal(r.snapshot.noPosition, null);
  await p.pass(2000);
  assert.equal(r.snapshot.noPosition, "none", "silence");
  await p.ride(2);
  assert.equal(r.snapshot.noPosition, null);
  for (let i = 0; i < 10; i++) {
    await p.pass(2000);
    await p.feed({ lat: 55, lon: -3, at: p.now() - 90_000 });
  }
  assert.equal(r.snapshot.noPosition, "behind", "they come, with a time before the last entry");
  r.pause();
  await p.pass(60_000);
  r.resume();
  await p.ride(2);
  assert.equal(r.snapshot.noPosition, null);
  r.pause();
  await p.pass(60_000);
  assert.equal(r.snapshot.noPosition, null, "nobody expects one during a pause");
});

test("a watch that has gone silent is started anew, but not one that isn't allowed", async (t) => {
  mock.timers.reset();
  mock.timers.enable({ apis: ["setTimeout"] });
  const watches: { ok: (p: object) => void; no: (e: object) => void }[] = [];
  const cleared: number[] = [];
  const before = ["navigator", "document"].map((name) => [name, Object.getOwnPropertyDescriptor(globalThis, name)] as const);
  t.after(() => {
    mock.timers.reset();
    for (const [name, was] of before) if (was) Object.defineProperty(globalThis, name, was);
      else delete (globalThis as Record<string, unknown>)[name];
  });
  Object.defineProperty(globalThis, "navigator", { configurable: true, value: { geolocation: { watchPosition: (ok: () => void, no: () => void) => watches.push({ ok, no }), clearWatch: (id: number) => cleared.push(id) } } });
  Object.defineProperty(globalThis, "document", { configurable: true, value: { hidden: false, addEventListener() {}, removeEventListener() {} } });
  const source = geolocation(() => {}, () => {});
  const pass = (ms: number) => mock.timers.tick(ms);
  pass(20_000);
  watches[0].ok({ coords: { latitude: 1, longitude: 1 }, timestamp: 1 });
  pass(20_000);
  assert.equal(watches.length, 1);
  pass(15_000);
  assert.equal(watches.length, 2);
  assert.deepEqual(cleared, [1]);
  pass(35_000);
  assert.equal(watches.length, 3);
  watches[2].no({ code: 1 });
  pass(300_000);
  assert.equal(watches.length, 3, "asking again would only ask the athlete again");
  source.stop();
});

test("the journal can't be read when the page opens: it says why, and tries again by itself", async (t) => {
  const p = phone(t);
  const first = await p.page();
  p.offline();
  await first.start("ada", "RIDE", false);
  await p.ride(10);
  first.finish();
  await settle();
  await first.start("ada", "RUN", false);
  p.server.instead = null;
  p.journal.unreadable = 2;
  const r = await p.page();
  assert.deepEqual([r.snapshot.phase, r.snapshot.broken], ["broken", "UnknownError"]);
  await p.pass(5000);
  assert.equal(r.snapshot.phase, "broken");
  await p.pass(5000);
  assert.deepEqual([r.snapshot.phase, r.snapshot.broken, r.snapshot.recording?.type], ["ready", null, "RUN"]);
  assert.equal(p.server.complete.size, 1, "and what was waiting is saved");
});

test("live: each point once, what was lost comes with the next one, and an update without points after 5 s", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", true);
  await settle();
  assert.deepEqual(p.live().map((a) => [a.body.state, a.body.points.seq]), [["RECORDING", []]]);
  await p.ride(4);
  p.offline();
  await p.ride(6);
  assert.equal(r.snapshot.friendsSee, false);
  p.server.instead = null;
  await p.ride(2);
  assert.equal(r.snapshot.friendsSee, true);
  assert.deepEqual(p.live().at(-1)!.body.points.seq, [2, 3, 4, 5]);
  const before = p.live().length;
  r.pause();
  await settle();
  await p.pass(5000);
  await p.pass(5000);
  assert.deepEqual(p.live().slice(before).map((a) => [a.body.state, a.body.points.seq.length]), Array(3).fill(["PAUSED", 0]));
  r.finish();
  await settle();
  assert.equal(p.live().at(-1)!.body.state, "FINISHED");
  const all = p.live().length;
  await p.pass(20_000);
  assert.equal(p.live().length, all);
});

test("live: one at a time, the newest 100 points at most; a hanging update holds nothing up", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", true);
  await settle();
  const real = p.server.send;
  let answer: () => void = () => {};
  // the next update hangs
  const hang = new Promise<void>((ok) => (answer = ok));
  (r as any).live.send = async (q: Parameters<typeof real>[0]) => {
    await hang;
    return real(q);
  };
  await p.ride(300);
  assert.equal(p.live().length, 1);
  assert.equal(r.snapshot.recording!.points.at.length, 150);
  answer();
  await settle();
  assert.deepEqual(p.live().slice(1).map((a) => a.body.points.seq.length), [1, 100]);
  assert.equal(p.live().at(-1)!.body.points.seq.at(-1), 149);
});

test("not shared: not a word to live", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", false);
  await p.ride(20);
  assert.equal(p.live().length, 0);
});

test("the simulated course: 8 m/s by the clock, also when a hidden tab's timers were held back", () => {
  mock.timers.enable({ apis: ["setInterval"] });
  let now = T0;
  const seen: Position[] = [];
  const source = simulated("RIDE", { lat: 54.6, lon: -3.13 }, true, () => now)((p) => seen.push(p), () => {});
  now += 60_000; // one tick after a minute
  mock.timers.tick(500);
  assert.deepEqual(seen.map((p) => (p.at - T0) / 1000), Array.from({ length: 30 }, (_, i) => (i + 1) * 2));
  source.moving(false);
  const stood = seen.at(-1)!;
  now += 10_000;
  mock.timers.tick(500);
  assert.deepEqual([seen.at(-1)!.lat, seen.at(-1)!.lon], [stood.lat, stood.lon]);
  now -= 3_600_000;
  mock.timers.tick(500);
  assert.equal(seen.at(-1)!.at, now, "a clock set back doesn't silence it");
  source.stop();
  mock.timers.reset();
  const way = course({ lat: 54.6, lon: -3.13 });
  const from = way.at();
  way.go(16);
  assert.notDeepEqual(way.at(), from);
});

const ends = (p: ReturnType<typeof phone>) => p.live().filter((a) => a.body.state === "FINISHED");

test("the end, finished without a network: told again right after the 200, as its athlete, whoever rides by then", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", true);
  await p.ride(4);
  p.offline();
  await p.ride(4);
  r.finish();
  await settle();
  assert.equal(ends(p).length, 1);
  await r.start("ben", "RUN", true);
  p.server.instead = null;
  r.wake();
  await settle();
  assert.equal(ends(p).length, 2);
  const end = ends(p)[1];
  assert.deepEqual([end.as, end.path, end.body.points.seq, end.body.movingSeconds], ["ada", "/api/athletes/ada/live", [2, 3], 8]);
  const saved = p.server.asked.findIndex((a) => a.method === "PUT" && a.body.points === 4);
  assert.ok(p.server.asked.lastIndexOf(end) > p.server.asked.findLastIndex((a) => a.method === "PUT") && saved >= 0, "after the activity was saved");
  await p.pass(60_000);
  assert.equal(ends(p).length, 2);
  assert.equal(r.snapshot.recording!.athleteId, "ben");
});

test("the end, after the tab was killed: the next page doesn't know, and tells it once it has saved the ride", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", true);
  await p.ride(4);
  p.offline();
  r.finish();
  await settle();
  const again = await p.page();
  p.server.asked = [];
  p.server.instead = null;
  again.wake();
  await settle();
  assert.deepEqual(ends(p).map((a) => [a.as, a.body.points.seq, a.body.distanceMeters]), [["ada", [0, 1], 11]]);
  assert.equal(p.journal.rows.size, 0);
});

test("the end is not told again after an hour, nor of a ride that wasn't shared, nor once it was heard", async (t) => {
  for (const [name, share, offline, later, times] of [["59 minutes", true, true, 59 * 60_000, 1], ["an hour", true, true, 3_600_000, 0], ["not shared", false, true, 0, 0], ["heard", true, false, 0, 1]] as const) {
    const p = phone(t);
    const r = await p.page();
    await r.start("ada", "RIDE", share);
    await p.ride(4);
    if (offline) p.offline();
    r.finish();
    await settle();
    if (offline) p.server.asked = [];
    p.clock.offset += later;
    p.server.instead = null;
    r.wake();
    await settle();
    await p.pass(10_000);
    assert.equal(p.server.complete.size, 1, name);
    assert.equal(ends(p).length, times, name);
  }
});

test("the end is told again and fails again, or is never answered: saving, the journal and the next ride don't notice", async (t) => {
  for (const answer of ["none", "never"]) {
    const p = phone(t);
    const r = await p.page();
    await r.start("ada", "RIDE", true);
    await p.ride(4);
    p.server.instead = ({ path }) => (path.endsWith("/live") ? { status: 0, json: null } : undefined);
    if (answer === "never") {
      const real = p.server.send;
      const hang: typeof real = (q) => (q.path.endsWith("/live") ? (p.server.asked.push(q as never), new Promise(() => {})) : real(q));
      for (const sender of [(r as any).live]) sender.send = hang;
    }
    r.finish();
    await settle();
    assert.equal(p.server.complete.size, 1);
    assert.equal(p.journal.rows.size, 0);
    assert.deepEqual([r.snapshot.saved?.points, r.snapshot.onPhone.length], [2, 0]);
    await p.pass(60_000);
    assert.equal(ends(p).length, answer === "never" ? 1 : 2, "no loop");
    assert.equal(p.server.asked.filter((a) => a.method === "PUT").length, 2);
    assert.equal(await r.start("ada", "RUN", false), true);
    assert.ok(r.snapshot.recording);
  }
});

test("the end is still on its way when the 200 comes: it isn't told twice if it was heard", async (t) => {
  const p = phone(t);
  const r = await p.page();
  await r.start("ada", "RIDE", true);
  await p.ride(4);
  let answer = () => {};
  const held = new Promise<void>((ok) => (answer = ok));
  const real = p.server.send;
  (r as any).live.send = async (q: Parameters<typeof real>[0]) => {
    await held;
    return real(q);
  };
  r.finish();
  await settle();
  assert.equal(p.server.complete.size, 1);
  assert.equal(p.journal.rows.size, 0);
  answer();
  await settle();
  assert.equal(ends(p).length, 1);
});
