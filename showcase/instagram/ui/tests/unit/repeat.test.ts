import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
import { Repeating } from "../../src/logic/repeat.ts";

/** A tab that the test hides and shows. */
class Tab {
  hidden = false;
  private readonly listeners = new Set<() => void>();
  addEventListener = (_: string, l: () => void) => void this.listeners.add(l);
  removeEventListener = (_: string, l: () => void) => void this.listeners.delete(l);
  get watched() {
    return this.listeners.size;
  }
  turn(hidden: boolean) {
    this.hidden = hidden;
    this.listeners.forEach((l) => l());
  }
}

const settle = async () => {
  for (let i = 0; i < 10; i++) await Promise.resolve();
};
function repeating(t: TestContext, every: () => number | null = () => 3000) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const tab = new Tab();
  const done: boolean[] = [];
  const waiting: (() => void)[] = [];
  let held = false;
  const r = new Repeating(async (again) => {
    done.push(again);
    if (held) await new Promise<void>((go) => waiting.push(go));
  }, every, tab);
  const pass = async (ms: number) => {
    t.mock.timers.tick(ms);
    await settle();
  };
  return { tab, done, r, pass, hold: () => (held = true), answer: async () => (waiting.shift()!(), await settle()) };
}

test("repeat: now, and again so long after each answer", async (t) => {
  const { done, r, pass } = repeating(t);
  r.begin();
  await settle();
  assert.deepEqual(done, [false]);
  await pass(2999);
  assert.equal(done.length, 1);
  await pass(1);
  await pass(3000);
  assert.deepEqual(done, [false, true, true]);
});

test("repeat: nothing while the tab is hidden, and at once when it is shown again", async (t) => {
  const { tab, done, r, pass } = repeating(t);
  r.begin();
  await settle();
  tab.turn(true);
  await pass(60_000);
  assert.equal(done.length, 1);
  tab.turn(false);
  await settle();
  assert.equal(done.length, 2);
  await pass(3000);
  assert.equal(done.length, 3);
});

test("repeat: shown again before its time is up: at once, and once", async (t) => {
  const { tab, done, r, pass } = repeating(t);
  r.begin();
  await settle();
  tab.turn(true);
  await pass(1000);
  tab.turn(false);
  await settle();
  assert.equal(done.length, 2);
  await pass(2999);
  assert.equal(done.length, 2);
});

test("repeat: one question at a time", async (t) => {
  const { tab, done, r, pass, hold, answer } = repeating(t);
  hold();
  r.begin();
  await pass(60_000);
  tab.turn(true);
  tab.turn(false);
  void r.now();
  await pass(0);
  assert.equal(done.length, 1);
  await answer();
  await pass(3000);
  assert.equal(done.length, 2);
});

test("repeat: null is never again, until somebody says now", async (t) => {
  let ms: number | null = null;
  const { done, r, pass } = repeating(t, () => ms);
  r.begin();
  await pass(60_000);
  assert.equal(done.length, 1);
  ms = 1000;
  await r.now();
  await pass(1000);
  assert.deepEqual(done, [false, false, true]);
});

test("repeat: ended, nothing is left behind", async (t) => {
  const { tab, done, r, pass } = repeating(t);
  r.begin();
  await settle();
  r.end();
  await pass(60_000);
  tab.turn(true);
  tab.turn(false);
  await settle();
  assert.deepEqual([done.length, tab.watched], [1, 0]);
});
