import { overConnections } from "../support/desk";
import { expect, test } from "../support/fixtures";
import { inRequestsOf, shuffled, titlesOf } from "../support/loans";
import { flaws, type ShownRow } from "../support/page-watch";
import { floor, hourAndMinute, MINUTE } from "../support/times";
import { differences, type Loan } from "../support/truth";
import { named } from "../support/wait";

// ACCEPTANCE.md J4. The hour moves on. No clock is touched.

test("J4 the hour moves on", async ({ journey }) => {
  const [a, b, c] = titlesOf("j4", 3);
  const app = await journey.open("/?window=last-60-minutes");
  const hour = { window: "last-60-minutes" as const };

  // Well within the first 15 s of a minute.
  if (Date.now() - floor(Date.now(), MINUTE) > 5000) await named(floor(Date.now(), MINUTE) + MINUTE + 1000);
  const from = Date.now();
  const m = floor(from, MINUTE);
  const before = (await journey.watch.until(from + 5000, "setup: the first title's loans", () => true, { ...hour, from })).rows[0]?.[1] ?? 0;
  const lentIn = (titleId: string, n: number, minute: number): Loan[] => Array.from({ length: n }, (_, i) => ({ titleId, at: Math.min(minute + (i % 60) * 1000, Date.now()) }));

  await test.step("1. A lent in minute m−59, B in m−58, C now", async () => {
    const loans = [...lentIn(a, before + 300, m - 59 * MINUTE), ...lentIn(b, before + 200, m - 58 * MINUTE), ...lentIn(c, before + 100, m)];
    const sent = Date.now();
    expect(sent - m, "setup: within the first 15 s of the minute").toBeLessThan(15_000);
    const receipts = await overConnections(journey.desk, inRequestsOf(500, shuffled(loans)), 8, { signal: journey.over.signal });
    journey.truth.add(loans);
    const boards = await journey.watch.counted(Math.max(...receipts.map((r) => r.acceptedAt!)), sent + 15_000, "within 15 s");
    journey.exact(boards);
    expect(boards[0].rows.slice(0, 3).map(([id]) => id), "the board reads A, B, C").toEqual([a, b, c]);
    expect(boards[0].start, "since minute m−59").toBe(m - 59 * MINUTE);
    const shown = await app.watch.until(sent + 15_000, "within 15 s the page reads A, B, C", (p) => p.rows.slice(0, 3).map(([id]) => id).join() === [a, b, c].join());
    expect(shown.start, "the page: since minute m−59").toBe(m - 59 * MINUTE);
    expect(await app.text("since"), "and it says so").toContain(hourAndMinute(m - 59 * MINUTE));
  });

  /** From that minute on, within 10 s: `gone` has left, `first` leads, and "since" has moved with the minute. */
  const minuteLater = async (minute: number, gone: string, first: string) => {
    await named(minute);
    const is = (ids: string[], start: number) => ids[0] === first && !ids.includes(gone) && start === minute - 59 * MINUTE;
    const [seen, shown] = await Promise.all([
      journey.watch.until(minute + 10_000, `within 10 s of the minute ${gone} is gone, ${first} leads, and "since" has moved`, (s) => is(s.rows.map(([id]) => id), s.start), { ...hour, from: minute }),
      app.watch.until(minute + 10_000, `within 10 s of the minute ${gone} is gone, ${first} leads, and "since" has moved`, (p) => is(p.rows.map(([id]) => id), p.start), minute),
    ]);
    expect(differences(seen, journey.truth), "and nothing else has changed").toEqual([]);
    expect(await app.text("since"), "the page says since when").toContain(hourAndMinute(minute - 59 * MINUTE));
    return shown;
  };
  const elementOf = (rows: ShownRow[], id: string) => rows.find((r) => r[0] === id)![3];

  await test.step("2. minute m+1: A is off that board, B leads", async () => {
    const was = await app.watch.now();
    const shown = await minuteLater(m + MINUTE, a, b);
    expect(elementOf(shown.rows, b), "B's row is the same element as before").toBe(elementOf(was.rows, b));
  });

  await test.step("3. minute m+2: B is gone too, C leads; all three have kept today and ever", async () => {
    await minuteLater(m + 2 * MINUTE, b, c);
    const now = Date.now();
    const boards = await journey.watch.counted(now, now + 30_000, "the figures after that");
    journey.exact(boards, "A, B and C have kept today and ever as the truth says");
    expect(boards.at(-1)!.rows.filter(([id]) => [a, b, c].includes(id)).length, "all three are listed in ever").toBe(3);
    expect(flaws(await app.watch.pictures(), app.watch.answers), "no row was missing or blank or changed its element").toEqual([]);
  });
});
