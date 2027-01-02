import assert from "node:assert/strict";
import { test } from "node:test";
import type { Draft } from "../../src/app/types.ts";
import { QUIET_MS, standingStill, stopped } from "../../src/logic/unfinished.ts";

const draft = (id: string, status: Draft["status"] = "uploading") => ({ id, status }) as Draft;
const ids = (all: Draft[]) => all.map((d) => d.id);

test("unfinished: begun in this browser and sent by none of its tabs: at once", () => {
  const still = standingStill([draft("a"), draft("b"), draft("c", "processing")], { begunHere: () => true, sending: new Set(["b"]), quietMs: () => 0 });
  assert.deepEqual([...still], ["a"]);
});

test("unfinished: one from elsewhere only when it has had no sign of life for long", () => {
  const about = (quiet: number, sending: string[] | null = []) => [...standingStill([draft("a")], { begunHere: () => false, sending: sending && new Set(sending), quietMs: () => quiet })];
  assert.deepEqual([about(0), about(QUIET_MS - 1), about(QUIET_MS)], [[], [], ["a"]]);
  assert.deepEqual(about(QUIET_MS, ["a"]), [], "another tab has it");
});

test("unfinished: a browser that can't tell what its tabs do waits for signs of life too", () => {
  const about = (quiet: number) => [...standingStill([draft("a")], { begunHere: () => true, sending: null, quietMs: () => quiet })];
  assert.deepEqual([about(0), about(QUIET_MS)], [[], ["a"]]);
});

test("unfinished: this page's own count by what they do", () => {
  const all = [draft("sending"), draft("finishing"), draft("stopped"), draft("still"), draft("unknown"), draft("over", "posted")];
  const phases: Record<string, "sending" | "finishing" | "stopped"> = { sending: "sending", finishing: "finishing", stopped: "stopped" };
  assert.deepEqual(ids(stopped(all, (id) => phases[id], new Set(["sending", "still", "over"]))), ["stopped", "still"]);
});
