import { askBoard, type BoardAnswer } from "../support/api";
import { overConnections } from "../support/desk";
import { expect, test } from "../support/fixtures";
import { inRequestsOf, lent, popular, shuffled, titlesOf } from "../support/loans";
import { moves } from "../support/page-watch";
import { misplaced, SHARDS, titlesIn } from "../support/shards";
import { MINUTE, windowAt } from "../support/times";
import { differences, listDifferences } from "../support/truth";

// ACCEPTANCE.md J1. A burst over four shards reads like one list.

test("J1 a burst over four shards reads like one list", async ({ journey }) => {
  const titles = shuffled(titlesOf("j1", 2000));
  let app!: Awaited<ReturnType<typeof journey.open>>;

  await test.step("1. last 60 minutes is empty; 20,000 loans of 2,000 titles come in", async () => {
    const before = await askBoard("last-60-minutes");
    expect(before.status).toBe(200);
    expect((before.body as BoardAnswer).titles, "last 60 minutes is empty").toEqual([]);
    app = await journey.open("/?window=last-60-minutes");
    expect((await app.watch.now()).rows, "and so it is on the page").toEqual([]);

    const from = Date.now();
    const loans = shuffled(lent(popular(titles, 20_000), () => from - Math.floor(Math.random() * 50 * MINUTE)));
    const requests = inRequestsOf(20, loans);
    expect([loans.length, requests.length], "setup: 20,000 loans in 1,000 requests").toEqual([20_000, 1000]);
    const receipts = await overConnections(journey.desk, requests, 50, { signal: journey.over.signal });
    journey.truth.add(loans);
    const last = Math.max(...receipts.map((r) => r.tries.at(-1)!.got));
    console.log(`  J1: handed in within ${((last - from) / 1000).toFixed(1)} s, ${receipts.reduce((n, r) => n + r.tries.length - 1, 0)} requests sent again`);

    const boards = await journey.counted(receipts, 30);
    const [hour, ...others] = boards;
    const right = journey.truth.top(windowAt("last-60-minutes", hour.computedAt));
    const all = journey.truth.count(windowAt("last-60-minutes", hour.computedAt));
    const cut = right.at(-1)![1];
    const tied = [...all.values()].filter((n) => n === cut).length;
    expect(all.size, "setup: more titles than a board holds").toBe(2000);
    expect(tied, "setup: many are equal at the cut").toBeGreaterThan(20);
    expect(right.filter(([, n]) => n === cut).length, "setup: and the cut goes through them").toBeLessThan(tied);
    expect(listDifferences(hour, right), "last 60 minutes is the truth's first 1,000: titles, order, counts").toEqual([]);
    expect(hour.loans, "last 60 minutes has 20,000 loans in all").toBe(20_000);
    expect(others.flatMap((s) => differences(s, journey.truth, { everyOne: false })), "today, this month and ever are right").toEqual([]);

    await app.watch.until(last + 30_000, "it has the counted figures", (p) => p.revision >= hour.revision);
  });

  await test.step("2. the four databases: each title is on one shard", async () => {
    const shards = await Promise.all(SHARDS.map((s) => titlesIn(s, titles[0].slice(0, titles[0].indexOf("-j1-") + 4))));
    expect(shards.flatMap((s) => [...s.keys()].filter((t) => !journey.truth.titles.has(t))), "setup: only this journey's titles").toEqual([]);
    expect(misplaced(shards, titles).slice(0, 10), "each of the 2,000 titles is on exactly one shard").toEqual([]);
    for (const s of SHARDS) expect(shards[s].size, `shard ${s} holds at least 300 of them`).toBeGreaterThanOrEqual(300);
    const answer = await askBoard("last-60-minutes");
    const first = (answer.body as BoardAnswer).titles.slice(0, 10);
    expect(new Set(first.map((t) => SHARDS.find((s) => shards[s].has(t.titleId)))).size, "the first ten come from at least two shards").toBeGreaterThanOrEqual(2);

    const { titles: rows, facts, ...rest } = answer.body as BoardAnswer;
    expect([...new Set(rows.flatMap((r) => Object.keys(r)))].sort(), "nothing in the answer tells which: a row has nothing else").toEqual(["author", "loans", "rank", "title", "titleId"]);
    expect([...Object.keys(rest), ...Object.keys(answer.headers)].filter((k) => /shard|partition/i.test(k)), "nor has the answer").toEqual([]);
    expect(facts.filter((f) => rows.some((r) => f.text.includes(r.titleId))), "nor do the facts name a title").toEqual([]);

    // Not asked for by ACCEPTANCE.md, but nobody would see it on a board that ends at rank 1,000.
    const ever = journey.truth.count(windowAt("ever", Date.now()));
    const wrong = titles.filter((t) => ever.get(t) !== SHARDS.reduce((n, s) => n + (shards[s].get(t) ?? 0), 0));
    expect(wrong.slice(0, 10).map((t) => `${t}: ${ever.get(t)} handed in, ${SHARDS.map((s) => shards[s].get(t) ?? 0).join(" + ")} counted`), "beyond ACCEPTANCE.md: also the titles below rank 1,000 have all their loans").toEqual([]);
  });

  await test.step("3. the open board, all the while", async () => {
    let pictures = await app.watch.pictures();
    if (!moves(pictures)) {
      // It all came with one publication, so nothing had a chance to move: one title overtakes others now, and the page is watched as before.
      console.log("  J1: no title moved during the burst; one overtakes others now");
      const at = Date.now();
      const receipt = await journey.handIn(Array.from({ length: 60 }, () => ({ titleId: titles[29], at })));
      const [hour] = await journey.counted([receipt], 30);
      await app.watch.until(at + 40_000, "the title that overtook others", (p) => p.revision >= hour.revision);
      pictures = await app.watch.pictures();
    }
    expect(await app.watch.flaws(pictures), "no row missing or blank, every title kept its element, neither revision nor countedUpTo went back").toEqual([]);
    expect(Math.max(...pictures.map((p) => p.rows.length)), "the page shows its hundred rows").toBeGreaterThanOrEqual(100);
    expect(moves(pictures), "setup: titles moved while the page was watched").toBeGreaterThan(0);
  });
});
