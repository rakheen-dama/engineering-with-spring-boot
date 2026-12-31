// Midnight in the network's time zone, with loans coming in all the while. Not a journey, and only to be had at that time.
//   node exploratory/change-of-day.ts          between 10 minutes and 1 minute before midnight; it says when that is
// At any other hour, on a fresh stack: a zone in which it is nearly midnight. Zones like Etc/GMT-5 have one at every full hour:
//   ../run.sh reset; docker compose -f ../compose.yaml -f exploratory/compose.other-zone.yaml up -d      with QA_ZONE=Etc/GMT-5 for both
import { sheet, sheets } from "../support/api.ts";
import { ZONE } from "../support/env.ts";
import { titlesOnEveryShard, titlesOf } from "../support/loans.ts";
import { addDays, dateOf, daySheet, dayStart, MINUTE, windowAt } from "../support/times.ts";
import { findSheet } from "../support/truth.ts";
import { by, named } from "../support/wait.ts";
import { attempt, check, main, seconds } from "./lib.ts";

const midnight = dayStart(addDays(dateOf(Date.now()), 1));
const left = midnight - Date.now();
if (left > 10 * MINUTE || left < 40_000) {
  console.error(`setup: midnight in ${ZONE} is at ${new Date(midnight).toISOString()}, in ${Math.round(left / MINUTE)} minutes; start this 10 to 1 minutes before it`);
  process.exit(2);
}

await main(async ({ rush, truth, exact, watch, desk }) => {
  await named(midnight - 25_000);
  const day = daySheet(midnight - 1);
  const [late] = titlesOf("late", 1);
  const sending = rush(titlesOnEveryShard("day", 8), 200, 50);
  const today = await watch.until(midnight + 15_000, "today is the new day", (s) => s.start === midnight, { window: "today", from: midnight }).catch(() => null);
  check(!!today, "within 10 s of midnight Today is the new day", today ? seconds(midnight, today.got) : "not within 15 s");
  if (today) check(today.got <= midnight + 10_000, "and no later");
  check(!today || !today.rows.some(([, n]) => n > truth.size + sending.loans.length), "it begins small", today?.rows[0]?.join(" ") ?? "");
  const before = await attempt("yesterday has a sheet", () => by(midnight + 15_000, "listed", async () => (await sheets()).sheets.find((s) => s.kind === "day" && s.id === day.id)));
  const receipts = await sending.done;
  truth.add(sending.loans);
  const boards = await exact("loans from before and after midnight", receipts, 30);
  check(!boards || boards.every((b) => b.window !== "today" || b.start === windowAt("today", Date.now()).start), "today is today");

  const lent = Array.from({ length: 30 }, () => ({ titleId: late, at: midnight - 1000 }));
  const were = findSheet((await sheets()).sheets, "day", day.id);
  const one = await desk.handIn(lent);
  truth.add(lent);
  await exact("lent in yesterday's last second, handed in today", [one], 30);
  await attempt("they are on yesterday's sheet, as come in later", () => by(Date.now() + 15_000, "yesterday's sheet has them", async () => {
    const now = findSheet((await sheets()).sheets, "day", day.id);
    return now.loans - were.loans === 30 && now.cameInLater - were.cameInLater === 30;
  }));
  await attempt("and it has every title as the truth says", async () => {
    const own = new Map((await sheet("day", day.id)).titles.map((t) => [t.titleId, t.loans]));
    for (const [id, n] of truth.count(day)) if (own.get(id) !== n) throw new Error(`${id}: ${own.get(id)} on the sheet, ${n} handed in`);
  });
  if (before) check(before.status === "open", "it is open", before.status);
});
