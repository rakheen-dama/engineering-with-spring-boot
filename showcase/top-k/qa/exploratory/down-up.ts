// `run.sh down` and `run.sh up` in the middle of a burst: nothing that was answered with 202 is lost, nothing counts twice, the sheets are as they
// were, and the board never goes back. Not a journey.
//   node exploratory/down-up.ts
import { sheets } from "../support/api.ts";
import { titlesOnEveryShard } from "../support/loans.ts";
import { sheetsAt } from "../support/times.ts";
import { named } from "../support/wait.ts";
import { attempt, check, main, runSh, seconds } from "./lib.ts";

let down = false;
await main(async ({ rush, truth, exact }) => {
  const before = await sheets();
  const sending = rush(titlesOnEveryShard("down", 8), 2000, 600);
  await named(sending.began + 6000);
  const from = Date.now();
  down = true;
  await runSh("down");
  await runSh("up", "--no-build");
  down = false;
  console.log(`      down and up took ${seconds(from)}`);
  await named(Date.now() + 5000);
  const receipts = await sending.enough();
  truth.add(sending.loans);
  await exact("down and up in the middle of a burst", receipts, 90);
  await attempt("the sheets are as they were", async () => {
    const after = await sheets();
    const listed = sheetsAt(Date.parse(after.computedAt)).map((s) => `${s.kind} ${s.id}`);
    for (const s of before.sheets.filter((s) => listed.includes(`${s.kind} ${s.id}`))) {
      const now = after.sheets.find((n) => n.kind === s.kind && n.id === s.id);
      if (now?.loans !== s.loans || now.cameInLater !== s.cameInLater) throw new Error(`${s.kind} ${s.id}: ${s.loans} loans, ${s.cameInLater} later; now ${now?.loans}, ${now?.cameInLater}`);
    }
  });
  check(Object.keys(sending.failures()).length > 0, "setup: it was really away", JSON.stringify(sending.failures()));
}, { remade: true, putBack: async () => { if (down) await runSh("up", "--no-build"); } });
