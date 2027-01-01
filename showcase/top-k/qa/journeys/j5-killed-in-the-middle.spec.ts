import { Rush } from "../support/desk";
import { expect, test } from "../support/fixtures";
import { titlesOnEveryShard } from "../support/loans";
import { SHARDS, titlesIn } from "../support/shards";
import { stoppedLine } from "../support/times";
import { plain } from "../support/screen";
import { named } from "../support/wait";

// ACCEPTANCE.md J5. Killed in the middle, on both sides of Kafka. Triggered from outside.

test("J5 killed in the middle, on both sides of Kafka", async ({ journey }) => {
  const [first, second] = [titlesOnEveryShard("j5a", 8), titlesOnEveryShard("j5b", 8)];
  const app = await journey.open("/?window=ever");
  const rush = (titles: string[]) => new Rush(journey.desk, { loansPerSecond: 2000, seconds: 20, titles, signal: journey.over.signal });
  let one!: Rush;
  let died!: { from: number; to: number };
  let stoppedAt = 0;

  await test.step("1. 2,000 loans a second for 20 s; loan-counter is killed after 8 s", async () => {
    one = rush(first);
    await named(one.began + 8000);
    died = await journey.kill("loan-counter");
    // What had been counted when it died, from the shards themselves.
    const counted = (await Promise.all(SHARDS.map((s) => titlesIn(s, first[0].slice(0, first[0].indexOf("-j5a-") + 5))))).reduce((n, s) => n + [...s.values()].reduce((x, y) => x + y, 0), 0);
    console.log(`  J5: killed with ${((counted / 40_000) * 100).toFixed(0)} % of the loans counted`);
    expect(counted, "setup: at least 10 % were counted").toBeGreaterThanOrEqual(4000);
    expect(counted, "setup: at most 90 % were counted").toBeLessThanOrEqual(36_000);

    const [seen, shown] = await Promise.all([
      journey.watch.until(died.from + 15_000, "within 15 s of the kill the board says `stopped`", (s) => s.state === "stopped", { from: died.from }),
      app.watch.until(died.from + 15_000, "within 15 s of the kill the page says `stopped`", (p) => p.state === "stopped", died.from),
    ]);
    stoppedAt = Math.max(seen.got, shown.at);
    expect(seen.countedUpTo, "with a time before the kill").toBeLessThan(died.to);
    expect(shown.countedUpTo, "the page: with a time before the kill").toBeLessThan(died.to);
    expect(plain(shown.line)).toContain(stoppedLine(shown.countedUpTo, Date.now()));
    expect(shown.rows.length, "and its figures are still there").toBeGreaterThan(0);

    // "Still": while loan-counter is down, not once it is back.
    await named(one.ends);
    const receipts = await Promise.race([one.done, named(one.ends + 10_000).then(() => null)]);
    expect(receipts ? 0 : one.unanswered(Infinity).length, "every request still gets its 202, with loan-counter down").toBe(0);
    journey.truth.add(one.loans);
    expect(one.loans.length, "setup: 40,000 loans").toBe(40_000);
    journey.keptAnswering(died.from, Date.now(), "the board keeps answering");
  });

  await test.step("2. loan-counter is started", async () => {
    const at = await journey.start("loan-counter");
    const boards = await journey.counted(one.receipts, 60, at);
    const until = Math.max(...boards.map((b) => b.got));
    const accepted = Math.max(...one.receipts.map((r) => r.acceptedAt!));
    // Until then never `live`: neither the board nor the page.
    const tooSoon = journey.watch.since(stoppedAt).filter((s) => s.status === 200 && s.countedUpTo <= accepted && s.state === "live");
    expect(tooSoon.map((s) => `${s.window}, revision ${s.revision}`), "never `live` before they were counted").toEqual([]);
    await app.watch.until(until + 10_000, "the page has them, too", (p) => p.countedUpTo > accepted);
    const pictures = await app.watch.since(stoppedAt);
    expect(pictures.filter((p) => p.countedUpTo <= accepted && p.state === "live").length, "nor did the page say `live`").toBe(0);
    journey.exact(boards);
  });

  await test.step("3. the same again; loan-ingest is killed after 8 s and started at once", async () => {
    const two = rush(second);
    await named(two.began + 8000);
    const { from } = await journey.kill("loan-ingest");
    await journey.start("loan-ingest");
    const receipts = await two.done; // each under its own key
    journey.truth.add(two.loans);
    const failed = two.receipts.flatMap((r) => r.tries).filter((t) => t.status !== 202);
    console.log(`  J5: answers other than 202: ${JSON.stringify(two.failures())}, the last one ${((Math.max(...failed.map((t) => t.got), from) - from) / 1000).toFixed(1)} s after the kill`);
    expect(failed.length, "requests fail for a while").toBeGreaterThan(0);
    expect(receipts.every((r) => r.acceptedAt), "each ends in 202").toBe(true);
    journey.exact(await journey.counted(receipts, 45), "exact: what the dead process had half sent counts not at all or once");
  });
});
