import { Rush } from "../support/desk";
import type { Seen } from "../support/board-watch";
import { expect, test } from "../support/fixtures";
import { titlesOnEveryShard } from "../support/loans";
import { plain } from "../support/screen";
import { SHARDS, shardOf } from "../support/shards";
import { stoppedLine, WINDOWS } from "../support/times";
import { named } from "../support/wait";

// ACCEPTANCE.md J6. A shard is gone, then all of them. Triggered from outside.

/** How many of a list's titles each shard has. */
const byShard = (s: Seen) => SHARDS.map((shard) => s.rows.filter(([id]) => shardOf(id) === shard).length);

test("J6 a shard is gone, then all of them", async ({ journey }) => {
  const [first, second] = [titlesOnEveryShard("j6a", 8), titlesOnEveryShard("j6b", 8)];
  const app = await journey.open("/?window=today");

  /** 500 loans a second come in; 5 s into it something goes, and comes back after `away` s. */
  const outage = async (titles: string[], away: number, goes: () => Promise<number>, comes: () => Promise<number>) => {
    const rush = new Rush(journey.desk, { loansPerSecond: 500, seconds: away + 15, titles, signal: journey.over.signal });
    // On every list before it happens: this journey's own titles, from every shard.
    await journey.watch.until(rush.began + 15_000, "setup: the first of them are on the board", (s) => titles.every((t) => s.rows.some(([id]) => id === t)), { window: "last-60-minutes" });
    await named(rush.began + 5000);
    const before = WINDOWS.map((w) => journey.watch.seen.findLast((s) => s.window === w && s.status === 200)!);
    const from = await goes();
    const [, shown] = await Promise.all([
      journey.watch.until(from + 15_000, "within 15 s the board says `stopped`", (s) => s.state === "stopped", { from }),
      app.watch.until(from + 15_000, "within 15 s the page says `stopped`", (p) => p.state === "stopped", from),
    ]);
    expect(plain(shown.line)).toContain(stoppedLine(shown.countedUpTo, Date.now()));
    expect(shown.rows.length, "the page's figures are still there").toBeGreaterThan(0);
    await named(from + away * 1000);
    // "Gets its 202" while it is away: 5 s are what the gateway gives one answer.
    expect(rush.unanswered(Date.now() - 5000).length, "every request gets its 202, though a shard is away").toBe(0);
    const at = await comes();
    const receipts = await rush.done;
    journey.truth.add(rush.loans);
    // Without anyone touching loan-counter: from the reopening, unless loans still came in later.
    const boards = await journey.counted(receipts, 60, at);
    await journey.untouched("loan-counter");

    // Every list from before the outage until it was over: those of all four shards, and about as many as there were.
    const all = journey.watch.since(from).filter((s) => s.status === 200);
    const quarterMissing = all.filter((s) => {
      const then = byShard(before[WINDOWS.indexOf(s.window)]);
      return byShard(s).some((n, shard) => n === 0 || n < then[shard] / 2);
    });
    expect(quarterMissing.slice(0, 5).map((s) => `${s.window}, revision ${s.revision}: ${byShard(s).join(" + ")} titles by shard, and before ${byShard(before[WINDOWS.indexOf(s.window)]).join(" + ")}`), "never a list with a quarter missing").toEqual([]);
    journey.keptAnswering(from, Date.now(), "the board keeps answering");
    journey.exact(boards);
    console.log(`  J6: counted ${((Math.max(...boards.map((b) => b.got)) - at) / 1000).toFixed(1)} s after it was back; answers other than 202: ${JSON.stringify(rush.failures())}`);
  };

  await test.step("1. loans_2 is closed for 30 s", () => outage(first, 30, () => journey.closeShard(2), () => journey.openShard(2)));
  await test.step("2. Postgres is killed for 40 s", () => outage(second, 40, async () => (await journey.kill("postgres")).from, () => journey.start("postgres")));
});
