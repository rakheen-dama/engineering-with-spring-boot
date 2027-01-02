import assert from "node:assert/strict";
import { test } from "node:test";
import { MOST_ALIVE, Stage, type Seen } from "../../src/logic/stage.ts";

// Which video plays, and which have a player at all. The window is 0 to 800.

function theatre(autoplay = true) {
  const places = new Map<string, Seen>();
  const log: string[] = [];
  const alive = new Set<string>();
  const playing = new Set<string>();
  const stage = new Stage(() => ({ top: 0, bottom: 800 }), autoplay);
  const enter = (id: string, top: number, height = 400) => {
    places.set(id, { top, bottom: top + height });
    return stage.enter(id, {
      where: () => places.get(id)!,
      play: () => (log.push(`play ${id}`), alive.add(id), playing.add(id)),
      pause: () => (log.push(`pause ${id}`), playing.delete(id)),
      release: () => (log.push(`release ${id}`), alive.delete(id), playing.delete(id)),
    });
  };
  const scroll = (by: number) => {
    places.forEach((p, id) => places.set(id, { top: p.top - by, bottom: p.bottom - by }));
    stage.look();
  };
  return { stage, enter, scroll, log, alive, playing };
}

test("stage: one plays at a time, the one in view", () => {
  const { stage, enter, scroll, playing } = theatre();
  for (let i = 0; i < 6; i++) enter(String(i), i * 600);
  stage.look();
  assert.deepEqual([...playing], ["0"], "1 is only partly in view");
  scroll(550);
  assert.deepEqual([...playing], ["1"]);
  scroll(-550);
  assert.deepEqual([...playing], ["0"]);
  scroll(10_000);
  assert.deepEqual([...playing], []);
});

test("stage: the one that plays isn't taken over by a neighbour while it is still in view", () => {
  const { stage, enter, scroll, playing } = theatre();
  enter("a", 0, 380);
  enter("b", 430, 380);
  stage.look();
  assert.deepEqual([...playing], ["a"]);
  scroll(30);
  assert.deepEqual([...playing], ["a"]);
  scroll(200);
  assert.deepEqual([...playing], ["b"]);
});

test("stage: one larger than the window plays while it fills it", () => {
  const { stage, enter, playing } = theatre();
  enter("tall", -300, 1600);
  stage.look();
  assert.deepEqual([...playing], ["tall"]);
});

test("stage: few players are alive, however far somebody scrolls", () => {
  const { stage, enter, scroll, alive, log } = theatre();
  for (let i = 0; i < 20; i++) enter(String(i), i * 500);
  stage.look();
  let most = 0;
  for (let i = 0; i < 19; i++) {
    scroll(500);
    most = Math.max(most, alive.size);
  }
  assert.equal(most, MOST_ALIVE);
  assert.ok(log.includes("release 0"));
  assert.ok(alive.has("19") && !alive.has("10"), "the nearest stay");
});

test("stage: nothing plays in a hidden tab, and it goes on when shown", () => {
  const { stage, enter, playing } = theatre();
  enter("a", 0);
  stage.look();
  stage.hide(true);
  assert.deepEqual([...playing], []);
  stage.look();
  assert.deepEqual([...playing], []);
  stage.hide(false);
  assert.deepEqual([...playing], ["a"]);
});

test("stage: paused by hand stays paused until it has been out of view", () => {
  const { stage, enter, scroll, playing } = theatre();
  enter("a", 0);
  stage.look();
  stage.byHand("a", false);
  scroll(10);
  stage.hide(true);
  stage.hide(false);
  assert.deepEqual([...playing], []);
  scroll(5000);
  scroll(-5010);
  assert.deepEqual([...playing], ["a"]);
});

test("stage: one that was stopped keeps its neighbours quiet while it is in view", () => {
  const { stage, enter, scroll, playing } = theatre();
  enter("a", 0, 380);
  enter("b", 400, 380);
  stage.look();
  stage.byHand("a", false);
  assert.deepEqual([...playing], []);
  scroll(50);
  assert.deepEqual([...playing], []);
  stage.byHand("b", true);
  assert.deepEqual([...playing], ["b"]);
  stage.byHand("b", false);
  scroll(300);
  stage.byHand("a", true);
  assert.deepEqual([...playing], [], "a isn't in view any more");
});

test("stage: at its end the next one in view begins, and it doesn't begin again by itself", () => {
  const { stage, enter, scroll, playing } = theatre();
  enter("a", 0, 380);
  enter("b", 400, 380);
  stage.look();
  stage.over("a");
  assert.deepEqual([...playing], ["b"]);
  stage.over("b");
  scroll(10);
  assert.deepEqual([...playing], []);
  scroll(5000);
  scroll(-5010);
  assert.deepEqual([...playing], ["a"]);
});

test("stage: with less motion wanted nothing starts by itself; a press starts it, and it stops out of view", () => {
  const { stage, enter, scroll, playing } = theatre(false);
  enter("a", 0);
  enter("b", 420, 300);
  stage.look();
  assert.deepEqual([...playing], []);
  stage.byHand("b", true);
  assert.deepEqual([...playing], ["b"]);
  stage.byHand("a", true);
  assert.deepEqual([...playing], ["a"], "still one at a time");
  scroll(5000);
  scroll(-5000);
  assert.deepEqual([...playing], []);
});

test("stage: one that leaves the page is released", () => {
  const { stage, enter, alive } = theatre();
  const leave = enter("a", 0);
  stage.look();
  leave();
  assert.equal(alive.size, 0);
  stage.look();
});
