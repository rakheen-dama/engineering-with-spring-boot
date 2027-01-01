import { readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import { board, desks } from "../support/api";
import { expect, test } from "../support/fixtures";
import { titlesOf } from "../support/loans";
import { plain } from "../support/screen";
import { stoppedLine } from "../support/times";
import { by, named, within } from "../support/wait";

// ACCEPTANCE.md J7. Kafka is gone; the desks remember. Triggered from outside.

/** What the 600 titles were lent before there was a Dueslip. */
const opening = readFileSync(new URL("../../contracts/data/opening.csv", import.meta.url), "utf8").trim().split("\n").slice(1).map((l) => Number(l.split(",")[1]));

test("J7 Kafka is gone; the desks remember", async ({ journey }) => {
  const [own] = titlesOf("j7", 1);
  const app = await journey.open("/?window=today");
  const branch = await journey.open("/desks");
  const [key, lentAt] = [randomUUID() as string, Date.now()];
  const loans = Array.from({ length: 20 }, () => ({ titleId: own, at: lentAt }));
  let killed!: { from: number; to: number };

  await test.step("1. 200 loans a second, 5 answers get lost, and after 10 s Kafka is killed", async () => {
    const before = await desks.now();
    await branch.by("lose-count").fill("5");
    await branch.by("lose-answers").click();
    await within(5, "setup: five answers are to be lost", async () => (await desks.now()).answersToLose === 5, 100);
    await branch.by("lend-rate").fill("200");
    await branch.by("lend-start").click();
    const began = Date.now();
    await within(5, "the desks lend 200 a second", async () => (await desks.now()).lending.loansPerSecond === 200, 100);
    await named(began + 10_000);
    const then = await desks.now();
    expect(then.answersToLose, "setup: the five answers have been lost").toBe(0);
    expect(then.requests.repeated - before.requests.repeated, "setup: and their requests were sent again").toBeGreaterThanOrEqual(5);

    killed = await journey.kill("kafka");
    const refused = await journey.desk.try(loans, key);
    expect([refused.status, refused.code], "a request gets 503 not-recorded").toEqual([503, "not-recorded"]);
    expect(refused.got - refused.sent, "within 5 s").toBeLessThanOrEqual(5000);
    const [, shown] = await Promise.all([
      journey.watch.until(killed.from + 15_000, "within 15 s the board says `stopped`", (s) => s.state === "stopped", { from: killed.from }),
      app.watch.until(killed.from + 15_000, "within 15 s the page says `stopped`", (p) => p.state === "stopped", killed.from),
    ]);
    expect(plain(shown.line)).toContain(stoppedLine(shown.countedUpTo, Date.now()));
    await branch.becomes("requests-waiting", "data-count", (n) => n > 0, killed.from + 30_000, "the desks' screen shows requests waiting to be handed in");
  });

  await test.step("2. Kafka is started after 30 s, and nobody lends any more", async () => {
    await named(killed.from + 30_000);
    journey.keptAnswering(killed.from, Date.now(), "the board still answers");
    const at = await journey.start("kafka");
    await branch.by("lend-stop").click();
    const again = journey.handIn(loans, { key });
    again.catch(() => {}); // heard below
    await by(at + 90_000, "within 90 s no request is waiting", async () => {
      const now = await desks.now();
      return now.lending.loansPerSecond === 0 && now.requests.waiting === 0;
    });
    await branch.becomes("requests-waiting", "data-count", 0, at + 90_000, "and the desks' screen says so");
    const receipt = await Promise.race([again, named(at + 90_000).then(() => { throw new Error("the test's own request has no 202 within 90 s"); })]);
    journey.exact(await journey.counted([receipt], 60), "the test's own request counts once");
  });

  await test.step("3. compare the books", async () => {
    const before = (await desks.now()).comparison?.id ?? 0;
    await branch.by("compare").click();
    // The stand-in gives itself 60 s for what is under way and 60 s for the board.
    const done = await within(130, "the books are compared", async () => {
      const { comparison } = await desks.now();
      return comparison && comparison.id > before && comparison.status !== "running" && comparison;
    });
    expect([done.status, done.reason], "the comparison came to its end").toEqual(["done", null]);
    const [ever, today, month] = (["ever", "today", "this-month"] as const).map((w) => done.windows.find((c) => c.window === w)!);
    expect(ever, "ever: all 600 titles compared, 0 differ").toMatchObject({ titlesCompared: 600, titlesNotListed: 0, differ: 0 });
    expect([today.differ, month.differ], "today and this month: 0 of the listed ones differ").toEqual([0, 0]);
    expect(today.titlesCompared, "setup: today there was something to compare").toBeGreaterThan(0);

    await branch.becomes("comparison", "data-id", done.id, Date.now() + 10_000, "the screen shows it");
    for (const c of [ever, today, month])
      expect([await branch.number(`comparison-${c.window}`, "data-compared"), await branch.number(`comparison-${c.window}`, "data-not-listed"), await branch.number(`comparison-${c.window}`, "data-differ")], `the screen says the same (${c.window})`).toEqual([c.titlesCompared, c.titlesNotListed, 0]);

    // The stand-in's word isn't enough: what it says it handed in must be on the public board, and nothing else.
    const { loans: books } = await desks.now();
    const sum = (await board("ever")).titles.filter((t) => /^hw-\d{4}$/.test(t.titleId)).reduce((n, t) => n + t.loans, 0);
    expect(sum, "the board's 600 titles have the opening figures and every loan the desks handed in, once").toBe(opening.reduce((a, b) => a + b, 0) + books.handedIn);
  });
});
