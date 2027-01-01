import { randomUUID } from "node:crypto";
import { send, sheet, sheets, title } from "../support/api";
import { acceptedAt } from "../support/desk";
import { expect, test } from "../support/fixtures";
import { titlesOf } from "../support/loans";
import { addDays, DAY, dateOf, dayInWords, daySheet, HOUR, hourSheet, MINUTE, momentOf, openUntilDay, WINDOWS, windowAt } from "../support/times";
import { calendarDifferences, findSheet, growthDifferences, totalIsOff, type Loan } from "../support/truth";
import { by } from "../support/wait";

// ACCEPTANCE.md J2. The van comes back.

test("J2 the van comes back", async ({ journey }) => {
  const [van, good] = titlesOf("j2", 2);
  const lentAt = (at: number, n: number, titleId = van): Loan[] => Array.from({ length: n }, () => ({ titleId, at }));

  await test.step("1. 60 loans lent 3 hours ago, 40 lent yesterday at 15:20, 5 lent now", async () => {
    const before = await sheets();
    const page = await journey.open(`/?window=last-60-minutes&title=${van}`);
    const now = Date.now();
    const [threeHoursAgo, yesterday] = [now - 3 * HOUR, addDays(dateOf(now), -1)];
    const at1520 = momentOf(yesterday, "15:20");
    const loans = [...lentAt(threeHoursAgo, 60), ...lentAt(at1520, 40), ...lentAt(now, 5)];
    const receipt = await journey.handIn(loans);
    const deadline = now + 15_000;

    const boards = await journey.watch.counted(receipt.acceptedAt!, deadline, "within 15 s");
    journey.exact(boards, "last 60 minutes 5; today, this month and ever as the truth says");
    expect(boards[0].rows.find(([id]) => id === van)?.[1], "last 60 minutes: 5").toBe(5);

    // The list of sheets, the first one that has them, and once.
    const after = await by(deadline, "within 15 s the sheets are counted", async () => {
      const all = await sheets();
      return Date.parse(all.countedUpTo) > receipt.acceptedAt! && all;
    });
    expect(calendarDifferences(after), "the sheets are those of the network's calendar").toEqual([]);
    expect(growthDifferences(before.sheets, after.sheets, journey.truth), "the sheets grew by exactly what came in, and \"came in later\" with them").toEqual([]);
    const [hour, day] = [hourSheet(threeHoursAgo), daySheet(at1520)];
    const grown = (kind: "hour" | "day", id: string) => findSheet(after.sheets, kind, id).loans - findSheet(before.sheets, kind, id).loans;
    expect(grown("hour", hour.id), "the sheet of the hour 3 hours ago grew by exactly 60").toBe(60);
    // Between midnight and 03:00 the 60 were lent yesterday, too.
    expect(grown("day", day.id), "yesterday's day sheet grew by exactly 40").toBe(threeHoursAgo < day.end ? 100 : 40);

    // 7 days after it; in the week before the clocks go forward it is the 8th (contracts/windows.md).
    const until = openUntilDay(day);
    expect(findSheet(after.sheets, "day", day.id), "yesterday is open until 7 days after it").toMatchObject({ status: "open", openUntilDay: until });
    // Each sheet by itself says the same, and how often this title is on it.
    for (const span of [hour, day]) {
      const own = await sheet(span.kind, span.id);
      const head = findSheet(after.sheets, span.kind, span.id);
      expect([own.loans, own.cameInLater, own.openUntilDay, own.status], `the sheet ${span.kind} ${span.id} itself`).toEqual([head.loans, head.cameInLater, head.openUntilDay, "open"]);
      expect(totalIsOff(own.loans, own.titles.map((t) => t.loans)), `the total of the sheet ${span.kind} ${span.id} is that of its titles`).toBe(false);
      expect(own.titles.find((t) => t.titleId === van)?.loans, `the title on the sheet ${span.kind} ${span.id}`).toBe(journey.truth.total(span));
    }

    // On the page: the title's panel, still within the 15 s.
    for (const [i, window] of WINDOWS.entries())
      await page.becomes(`title-window-${window}`, "data-loans", journey.truth.total(windowAt(window, boards[i].computedAt)), deadline, `within 15 s the title's panel says how often it was lent (${window})`);
    await page.becomes(`title-day-${day.id}`, "data-loans", journey.truth.total(day), deadline, "within 15 s the panel says how often yesterday");
    const own = await title(van);
    expect(own.windows.map((w) => [w.window, w.loans])).toEqual(WINDOWS.map((w, i) => [w, journey.truth.total(windowAt(w, boards[i].computedAt))]));

    // And the sheet on its page.
    const head = findSheet(after.sheets, "day", day.id);
    const office = await journey.open(`/sheets/day/${day.id}`);
    await office.becomes("sheet", "data-loans", head.loans, Date.now() + 10_000, "the sheet's page has the loans");
    expect(await office.number("sheet", "data-later"), "and how many came in later").toBe(head.cameInLater);
    expect(await office.text("sheet-status"), "and until when it is open").toMatch(new RegExp(`open until ${dayInWords(until)}`, "i"));
  });

  await test.step("2. too old, in the future, and in the year 0: refused whole, and nothing is stuck", async () => {
    // Also from here on: whatever of these counted would be seen in the van's own figures.
    const now = Date.now();
    const nine = lentAt(now, 9);
    const refused = async (loans: (Loan | string)[], code: string, places: number[]) => {
      const list = loans.map((l) => (typeof l === "string" ? { titleId: van, loanedAt: l } : { titleId: l.titleId, loanedAt: new Date(l.at).toISOString() }));
      const call = journey.desk.request([], randomUUID());
      const answer = await send({ ...call, body: { loans: list } });
      expect([answer.status, answer.code, answer.body?.refused], `422 ${code}`).toEqual([422, code, places]);
    };
    await refused([...nine.slice(0, 4), { titleId: van, at: now - 8 * DAY }, ...nine.slice(4)], "too-old", [4]);
    await refused([{ titleId: van, at: Date.now() + 5 * MINUTE }], "clock-ahead", [0]);
    await refused(["0000-01-01T00:00:00Z"], "too-old", [0]);

    const from = Date.now();
    const answer = await journey.desk.try(lentAt(from, 20, good));
    expect(answer.status, "a good request right afterwards is taken").toBe(202);
    journey.truth.add(lentAt(from, 20, good));
    const boards = await journey.watch.counted(acceptedAt(answer, 20), from + 15_000, "a good request right afterwards is counted within 15 s");
    journey.exact(boards, "it counts, and none of the refused loans does");
  });
});
