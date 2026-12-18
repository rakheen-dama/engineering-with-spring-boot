import { setTimeout as sleep } from "node:timers/promises";
import { by } from "../support/api";
import { expect, test } from "../support/fixtures";
import { OutsidePage } from "../support/page";
import { deadlocks, paymentsBetween, REPORTED_MS } from "../support/stack";
import { atOnce } from "../support/together";
import { freshKey } from "../support/people";

// ACCEPTANCE.md J2. Two people pay each other at the same moment.

test("J2 two people pay each other at the same moment", async ({ journey, world, openAs }) => {
  const [ada, ben, dan] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben", 10_000), journey.person("Dan", 5000)]);

  await test.step("1. back and forth: 1.00, 100 times each way", async () => {
    await sleep(REPORTED_MS); // what came before is on the counter
    const before = deadlocks();
    const page = await openAs(ada);
    const outside = new OutsidePage(page);
    await outside.open();
    await page.getByTestId("back-one").fill(ada.handle);
    await page.getByTestId("back-two").fill(ben.handle);
    const started = page.waitForResponse((r) => r.url().endsWith("/api/demo/crowd/runs") && r.request().method() === "POST");
    const pressed = Date.now();
    await page.getByTestId("back-start").click();
    const { id } = await (await started).json();
    const run = await by(pressed + 30_000, "the run is over", async () => {
      const run = await world.run(id);
      return run.state === "done" || run.state === "failed" ? run : null;
    });
    const over = Date.now();
    console.log(`  over ${over - pressed} ms after pressing: ${JSON.stringify(run.told)}`);
    expect([run.state, run.told.paid, run.told.refused], "200 paid, 0 refused").toEqual(["done", 200, 0]);
    expect([run.told.failed, run.told.givenUp, run.told.waiting], "0 errors, and none without an answer").toEqual([0, 0, 0]);
    expect([await ada.balance(), await ben.balance()]).toEqual([10_000, 10_000]);
    expect(paymentsBetween(ada.handle, ben.handle), "each payment is one movement").toEqual({ movements: 200, keys: 200 });
    await expect(page.getByTestId("crowd-run")).toHaveAttribute("data-state", "done");
    await expect(page.getByTestId("told-paid")).toHaveText("200");
    await expect(page.getByTestId("crowd-ledger")).toHaveAttribute("data-agrees", "true");
    await sleep(Math.max(0, over + REPORTED_MS - Date.now()));
    expect(deadlocks(), "deadlocks in the wallet's database").toBeLessThanOrEqual(before);
  });

  await test.step("2. Dan has 50.00 and sends 20 times 10.00 at once", async () => {
    const adaBefore = await ada.balance();
    const answers = await atOnce(Array.from({ length: 20 }, () => dan.prepareTransfer(ada, 1000)));
    expect(answers.filter((a) => a.status === 201)).toHaveLength(5);
    expect(answers.filter((a) => a.status !== 201).map((a) => `${a.status} ${a.body.code}`)).toEqual(Array(15).fill("422 insufficient-funds"));
    expect([await dan.balance(), await ada.balance()]).toEqual([0, adaBefore + 5000]);
  });

  await test.step("3. Dan has 50.00 again: a cash-out and a payment at the same moment", async () => {
    await dan.topUp(5000);
    expect(await dan.balance()).toBe(5000);
    const benBefore = await ben.balance();
    const [cashOut, payment] = await atOnce([await dan.prepareCashOut(5000), dan.prepareTransfer(ben, 5000, freshKey())]);
    console.log(`  cash-out ${cashOut.status}, payment ${payment.status}`);
    const refused = [cashOut, payment].filter((a) => a.status === 422);
    expect(refused.map((a) => a.body.code), "exactly one is refused").toEqual(["insufficient-funds"]);
    expect([cashOut.status === 202, payment.status === 201].filter(Boolean), "exactly one succeeds").toHaveLength(1);
    expect(await dan.balance()).toBe(0);
    expect(await ben.balance()).toBe(benBefore + (payment.status === 201 ? 5000 : 0));
    const least = (await dan.movements()).reverse().reduce((so, m) => ({ now: so.now + m.effect, least: Math.min(so.least, so.now + m.effect) }), { now: 0, least: 0 });
    expect(least, "never less than 0.00 on the way").toEqual({ now: 0, least: 0 });
  });
});
