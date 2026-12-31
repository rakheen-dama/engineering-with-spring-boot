import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { boardAt, screenAt } from "../../src/logic/address.ts";
import { freshnessLine } from "../../src/logic/freshness.ts";
import { Failure } from "../../src/logic/http.ts";
import { insist } from "../../src/logic/insist.ts";
import { arrange, shelf, wallShelf } from "../../src/logic/rows.ts";
import { cloth, CLOTHS, initials } from "../../src/logic/spine.ts";
import { sheetName, shortSheetName } from "../../src/logic/times.ts";
import type { Row, State } from "../../src/logic/types.ts";
import { since } from "../../src/logic/windows.ts";

const vectors = JSON.parse(readFileSync(new URL("../../../contracts/vectors/freshness.json", import.meta.url), "utf8"));
for (const c of vectors.cases) test(`the line: ${c.name}`, () => assert.equal(freshnessLine(c.state as State, c), c.text));
test("the line: offline", () => {
  for (const c of vectors.offline) assert.equal(freshnessLine("offline", c), c.text);
  assert.equal(freshnessLine("offline", null), "Can't reach the board.");
});

const row = (titleId: string, rank: number, loans: number): Row => ({ titleId, rank, loans, title: titleId, author: null });
test("held rows keep their places, and only the figures change", () => {
  const before = arrange([], [row("a", 1, 9), row("b", 2, 8), row("c", 3, 7)], false);
  const after = [row("c", 1, 12), row("a", 2, 10), row("d", 3, 9)];
  assert.deepEqual(arrange(before, after, true).map((p) => [p.titleId, p.slot, p.rank, p.loans]), [["a", 0, 2, 10], ["b", 1, null, null], ["c", 2, 1, 12]], "b left the list: nobody told its count; d waits");
  assert.deepEqual(arrange(before, after, false).map((p) => [p.titleId, p.slot]), [["c", 0], ["a", 1], ["d", 2]]);
});

test("no two places of a list lie on each other, and all lie inside", () => {
  for (const [name, s, width, height] of [...[320, 358, 700, 1216, 1340].map((w) => [String(w), shelf(w, 16), w, 1e6] as const), ...[[1860, 850], [3700, 1800], [1000, 1700], [360, 700]].map(([w, h]) => [`wall ${w}x${h}`, wallShelf(w, h), w, h] as const)]) {
    const all = Array.from({ length: s.room }, (_, i) => s.at(i));
    all.forEach((a, i) => {
      assert.ok(a.x >= 0 && a.x + a.w <= width + 1 && a.y + a.h <= Math.min(height, s.height(s.room)) + 1, `${name}: ${i} inside`);
      all.slice(i + 1).forEach((b, j) => assert.ok(a.x + a.w <= b.x || b.x + b.w <= a.x || a.y + a.h <= b.y || b.y + b.h <= a.y, `${name}: ${i} and ${i + 1 + j}`));
    });
  }
});

test("spines", () => {
  assert.equal(initials("hw-1", "The Salt Orchard"), "SO");
  assert.equal(initials("hw-1", "A Lantern for Winter"), "LF");
  assert.equal(initials("hw-1", "Tides"), "TI");
  assert.equal(initials("hw-1", "The"), "TH");
  assert.equal(initials("qa-1-a", null), "Q1");
  assert.equal(cloth("qa-1-a", null), null);
  const used = new Set(Array.from({ length: 600 }, (_, i) => cloth(`hw-${String(i + 1).padStart(4, "0")}`, "x")));
  assert.equal(used.size, CLOTHS);
});

test("spans, in the network's zone", () => {
  const zone = "Europe/London";
  assert.equal(since("last-60-minutes", zone, "2026-12-30T13:08:00.000Z", "2026-12-30T14:07:42.500Z"), "since 13:08");
  assert.equal(since("last-60-minutes", zone, "2026-07-01T12:08:00.000Z", "2026-07-01T13:07:42.500Z"), "since 13:08");
  assert.equal(since("last-60-minutes", zone, "2026-12-30T23:20:00.000Z", "2026-12-31T00:19:42.500Z"), "since 23:20 on 30 December");
  assert.equal(since("today", zone, "2026-12-30T00:00:00.000Z", "2026-12-31T00:30:00.000Z"), "since 00:00 on 30 December");
  assert.equal(since("this-month", zone, "2026-12-01T00:00:00.000Z", "2026-12-30T14:07:42.500Z"), "since 1 December");
  assert.equal(since("ever", zone, null, "2026-12-30T14:07:42.500Z"), "since the first loan");
});

test("what a sheet is called", () => {
  const zone = "Europe/London";
  assert.equal(sheetName("day", zone, "2026-12-29T00:00:00.000Z", "2026-12-30T00:00:00.000Z"), "Tuesday 29 December");
  assert.equal(shortSheetName("day", zone, "2026-12-29T00:00:00.000Z", "2026-12-30T00:00:00.000Z"), "Tue 29 December");
  assert.equal(sheetName("month", zone, "2026-06-30T23:00:00.000Z", "2026-07-31T23:00:00.000Z"), "July 2026");
  assert.equal(sheetName("hour", zone, "2026-12-30T13:00:00.000Z", "2026-12-30T14:00:00.000Z"), "13:00 to 14:00 on 30 December");
  assert.equal(shortSheetName("hour", zone, "2026-12-30T13:00:00.000Z", "2026-12-30T14:00:00.000Z"), "13:00 to 14:00, 30 Dec");
  const twice = ["2026-10-25T00:00:00.000Z", "2026-10-25T01:00:00.000Z"].map((s) => sheetName("hour", zone, s, new Date(Date.parse(s) + 3_600_000).toISOString()));
  assert.notEqual(twice[0], twice[1], "the night the clocks go back has two hours from 01:00");
});

test("addresses", () => {
  assert.deepEqual(screenAt("/"), { name: "board", window: "last-60-minutes", title: null, wall: false });
  assert.deepEqual(screenAt("/?window=ever&title=a:b.c&wall=1"), { name: "board", window: "ever", title: "a:b.c", wall: true });
  assert.deepEqual(screenAt("/?window=yesterday"), { name: "board", window: "last-60-minutes", title: null, wall: false });
  assert.deepEqual(screenAt(boardAt({ window: "today", title: "a:b" })), { name: "board", window: "today", title: "a:b", wall: false });
  assert.deepEqual(screenAt("/sheets/hour/2026-12-30T13Z"), { name: "sheets", open: { kind: "hour", id: "2026-12-30T13Z" } });
  for (const nowhere of ["/sheets/week/2026-12-29", "/sheets/day/2026%2d12", "/sheets/day/a/b", "/x"]) assert.equal(screenAt(nowhere).name, "nowhere", nowhere);
});

test("a lost answer is asked for again, a refusal isn't", async () => {
  const after = (...answers: (number | "ok")[]) => {
    let calls = 0;
    return [async () => {
      const a = answers[calls++];
      if (a !== "ok") throw new Failure(a);
      return calls;
    }, () => calls] as const;
  };
  const at = async () => {};
  assert.equal(await insist(after(0, 502, "ok")[0], at), 3);
  const [refused, times] = after(400, "ok");
  await assert.rejects(insist(refused, at));
  assert.equal(times(), 1);
  const [never, tries] = after(0, 0, 0, "ok");
  await assert.rejects(insist(never, at));
  assert.equal(tries(), 3);
});
