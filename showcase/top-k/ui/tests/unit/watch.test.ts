import assert from "node:assert/strict";
import { test } from "node:test";
import { Failure } from "../../src/logic/http.ts";
import { Memory, Watch, type Clock } from "../../src/logic/watch.ts";

// contracts/freshness.md, "Asking", with a clock that only the test moves.
interface Answer { revision: number; path?: string }
interface Asked { path: string; at: number; signal: AbortSignal; answer: (a: Answer) => Promise<void>; fail: (status: number, code?: string) => Promise<void> }
const settled = () => new Promise<void>((r) => setImmediate(r));

function world(stay = false, memory = new Memory()) {
  let now = 0;
  let timers: { at: number; then: () => void }[] = [];
  const clock: Clock = {
    now: () => now,
    after(ms, then) {
      const timer = { at: now + ms, then };
      timers.push(timer);
      return () => void (timers = timers.filter((t) => t !== timer));
    },
  };
  const asked: Asked[] = [];
  const watch = new Watch<Answer>((path, signal) => new Promise((resolve, reject) => asked.push({
    path, signal, at: now, answer: (a) => (resolve(a), settled()), fail: (status, code) => (reject(new Failure(status, { code })), settled()),
  })), { clock, stay, memory, pause: () => 2000 });
  const pass = async (ms: number) => {
    now += ms;
    const due = timers.filter((t) => t.at <= now);
    timers = timers.filter((t) => t.at > now);
    due.forEach((t) => t.then());
    await settled();
  };
  return { watch, asked, pass };
}

test("2 s after it asked last, never twice at once", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  await pass(500);
  await asked[0].answer({ revision: 1 });
  await pass(1499);
  assert.equal(asked.length, 1);
  await pass(1);
  assert.equal(asked.length, 2);
  await pass(4900);
  assert.equal(asked.length, 2, "one question is still open");
  await asked[1].answer({ revision: 2 });
  await pass(0);
  assert.equal(asked.length, 3, "2 s are over: at once");
});

test("offline after the first question that fails; the last figures stay; the next answer ends it", async () => {
  for (const [status, code] of [[0], [502, "upstream-unavailable"], [503, "figures-unavailable"], [504, "upstream-timeout"], [500, "unexpected"]] as const) {
    const { watch, asked, pass } = world();
    watch.point("/a");
    await asked[0].answer({ revision: 5 });
    await pass(2000);
    await asked[1].fail(status, code);
    assert.deepEqual([watch.view.offline, watch.view.data?.revision], [true, 5], String(status));
    await pass(2000);
    await asked[2].answer({ revision: 5 });
    assert.equal(watch.view.offline, false);
  }
});

test("a single busy isn't offline, the second in a row is", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  const next = async (n: number, answer: (a: Asked) => Promise<void>) => {
    await answer(asked[n]);
    await pass(2000);
    return watch.view.offline;
  };
  assert.equal(await next(0, (a) => a.answer({ revision: 1 })), false);
  assert.equal(await next(1, (a) => a.fail(503, "busy")), false);
  assert.equal(await next(2, (a) => a.answer({ revision: 1 })), false);
  assert.equal(await next(3, (a) => a.fail(503, "busy")), false);
  assert.equal(await next(4, (a) => a.fail(503, "busy")), true);
});

test("an older revision is no answer: the figures shown stay, and nothing calls them live", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  await asked[0].answer({ revision: 9 });
  await pass(2000);
  await asked[1].answer({ revision: 8 });
  assert.deepEqual([watch.view.data?.revision, watch.view.offline], [9, true]);
  await pass(2000);
  await asked[2].answer({ revision: 9 });
  assert.deepEqual([watch.view.data?.revision, watch.view.offline], [9, false]);
});

test("another path: the old figures stay until it has answered; revisions are each path's own", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  await asked[0].answer({ revision: 9 });
  watch.point("/b");
  assert.deepEqual([watch.view.path, watch.view.wanted, asked[1].path], ["/a", "/b", "/b"]);
  await asked[1].answer({ revision: 3 });
  assert.deepEqual([watch.view.path, watch.view.data?.revision, watch.view.offline], ["/b", 3, false]);
  await pass(2000);
  watch.point("/a");
  assert.equal(asked[2].signal.aborted, true, "nobody waits for /b any more");
  await asked[2].answer({ revision: 4 });
  assert.equal(watch.view.path, "/b", "and its answer changes nothing");
  await asked[3].fail(502);
  assert.deepEqual([watch.view.path, watch.view.data?.revision, watch.view.offline], ["/a", 9, true], "the last figures it had of /a");
});

test("no figures for the next path: the page says so, a wall stays where it is", async () => {
  for (const stay of [false, true]) {
    const { watch, asked } = world(stay);
    watch.point("/a");
    await asked[0].answer({ revision: 1 });
    watch.point("/b");
    await asked[1].fail(0);
    assert.deepEqual([watch.view.path, watch.view.data?.revision, watch.view.offline], stay ? ["/a", 1, true] : ["/b", undefined, true]);
  }
});

test("a hidden tab doesn't ask; shown again it asks at once, and says that its figures are old", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  await asked[0].answer({ revision: 1 });
  watch.hide();
  await pass(60_000);
  assert.equal(asked.length, 1);
  watch.show();
  assert.equal(asked.length, 2);
  assert.equal(watch.view.waking, true);
  await asked[1].answer({ revision: 2 });
  assert.equal(watch.view.waking, false);
  await pass(2000);
  assert.equal(asked.length, 3);
});

test("hidden with a question open: its answer counts, and the next waits", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  watch.hide();
  await asked[0].answer({ revision: 1 });
  await pass(60_000);
  assert.deepEqual([watch.view.data?.revision, asked.length], [1, 1]);
});

test("what an action answered isn't overwritten by an older question", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  await asked[0].answer({ revision: 0, path: "before" });
  await pass(2000);
  watch.take({ revision: 0, path: "after" });
  await asked[1].answer({ revision: 0, path: "before" });
  assert.equal(watch.view.data?.path, "after");
  await pass(2000);
  assert.equal(asked.length, 3);
});

test("stopped: nothing is asked and nothing is shown", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  watch.point(null);
  assert.equal(asked[0].signal.aborted, true);
  await asked[0].answer({ revision: 1 });
  await pass(60_000);
  assert.deepEqual([watch.view.data, asked.length], [null, 1]);
});

test("shown again with a question still open, its figures are old too", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a");
  await asked[0].answer({ revision: 1 });
  await pass(2000);
  watch.hide();
  watch.show();
  assert.deepEqual([asked.length, watch.view.waking], [2, true]);
});

test("another watch of the same page knows the last figures, and the revision they had", async () => {
  const memory = new Memory();
  const before = world(false, memory);
  before.watch.point("/a");
  await before.asked[0].answer({ revision: 9 });
  before.watch.point(null);
  const { watch, asked, pass } = world(false, memory);
  watch.point("/a");
  assert.deepEqual([watch.view.data?.revision, watch.view.waking], [9, true], "there at once, but nothing calls them live");
  await asked[0].answer({ revision: 8 });
  assert.deepEqual([watch.view.data?.revision, watch.view.offline], [9, true]);
  await pass(2000);
  await asked[1].answer({ revision: 10 });
  assert.deepEqual([watch.view.data?.revision, watch.view.offline, watch.view.waking], [10, false, false]);
});

test("more of the same thing: what is shown stays if it can't be had, and an older one is refused", async () => {
  const { watch, asked, pass } = world();
  watch.point("/a?limit=100");
  await asked[0].answer({ revision: 5 });
  watch.point("/a?limit=1000");
  await asked[1].fail(502);
  assert.deepEqual([watch.view.path, watch.view.data?.revision, watch.view.offline], ["/a?limit=100", 5, true]);
  await pass(2000);
  await asked[2].answer({ revision: 4 });
  assert.deepEqual([watch.view.data?.revision, watch.view.offline], [5, true]);
  await pass(2000);
  await asked[3].answer({ revision: 5 });
  assert.deepEqual([watch.view.path, watch.view.offline], ["/a?limit=1000", false]);
});

test("the memory forgets old figures, never how new they were", () => {
  const memory = new Memory(2);
  for (const n of [1, 2, 3]) memory.keep(`/${n}`, { revision: n });
  assert.equal(memory.last("/1"), null);
  assert.equal(memory.newest("/1"), 1);
  assert.deepEqual(memory.last("/3"), { path: "/3", data: { revision: 3 } });
});
