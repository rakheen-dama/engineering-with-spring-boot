import assert from "node:assert/strict";
import { test } from "node:test";
import { Failure } from "../../src/logic/http.ts";
import { LastWins } from "../../src/logic/last.ts";

const settled = () => new Promise<void>((r) => setImmediate(r));
function desk() {
  const things = new LastWins(async () => {});
  const sent: { what: string; answer: () => Promise<void>; lose: () => Promise<void> }[] = [];
  const got: string[] = [];
  const press = (what: string) => things.press(() => new Promise<string>((resolve, reject) => sent.push({
    what, answer: () => (resolve(what), settled()), lose: () => (reject(new Failure(0)), settled()),
  })), (answer) => got.push(answer));
  return { press, sent, got };
}

test("the last press is sent at once, and again once the one before is out of the way", async () => {
  const { press, sent, got } = desk();
  const start = press("start");
  const stop = press("stop");
  assert.deepEqual(sent.map((s) => s.what), ["start", "stop"]);
  await sent[1].answer();
  assert.deepEqual(got, ["stop"]);
  await sent[0].answer(); // done after stop, perhaps
  assert.equal(await start, false, "nobody waits for it any more");
  assert.deepEqual(sent.map((s) => s.what), ["start", "stop", "stop"]);
  await sent[2].answer();
  assert.equal(await stop, true);
  assert.deepEqual(got, ["stop", "stop"], "and never start's answer");
});

test("what was overtaken isn't asked for again, even if its answer got lost", async () => {
  const { press, sent } = desk();
  const start = press("start");
  const stop = press("stop");
  await sent[0].lose();
  assert.equal(await start, false);
  await sent[1].answer();
  await sent[2].answer();
  assert.equal(await stop, true);
  assert.deepEqual(sent.map((s) => s.what), ["start", "stop", "stop"]);
});

test("alone it is sent once, and three times if no answer comes; then it says so", async () => {
  const { press, sent } = desk();
  const alone = press("start");
  await sent[0].answer();
  assert.equal(await alone, true);
  assert.equal(sent.length, 1);
  const lost = assert.rejects(press("stop"), Failure);
  for (const n of [1, 2, 3]) await sent[n].lose();
  await lost;
  assert.equal(sent.length, 4);
});
