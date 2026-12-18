import { setTimeout as sleep } from "node:timers/promises";
import { by, left } from "../support/api";
import { expect, test } from "../support/fixtures";
import { actAs, OutsidePage, WalletPage } from "../support/page";
import { shopBooks } from "../support/stack";
import type { Run } from "../support/world";

// ACCEPTANCE.md J6. wallet-service is killed in the lunch rush. Triggered from outside.

test("J6 wallet-service is killed in the lunch rush", async ({ journey, world, openAs }) => {
  test.setTimeout(7 * 60_000);
  const [shop, supplier] = await Promise.all([journey.shop("Chloe's Café"), journey.person("Bean Merchants")]);
  const page = await openAs(shop);
  const outside = new OutsidePage(page);
  const seen: { at: number; run: Run }[] = [];
  let id = "";
  let started = 0;
  let restarted = 0;

  /** The tally now; what was seen is kept, to tell "waiting" from "going on". */
  const tally = async () => {
    const run = await world.run(id);
    seen.push({ at: Date.now(), run });
    return run;
  };

  await test.step("1. the lunch rush at a new shop", async () => {
    await outside.open();
    await page.getByTestId("rush-shop").fill(shop.handle);
    const answered = page.waitForResponse((r) => r.url().endsWith("/api/demo/crowd/runs") && r.request().method() === "POST");
    started = Date.now();
    await page.getByTestId("rush-start").click();
    id = (await (await answered).json()).id;
    await expect(page.getByTestId("crowd-run")).toHaveAttribute("data-run-id", id);
  });

  await test.step("2. killed 5 s after the first payment, and started again at once", async () => {
    await by(started + 120_000, "the first payment", async () => (await world.run(id)).firstPaymentAt !== null, 100);
    await sleep(5000);
    journey.kill("wallet-service");
    const killed = Date.now();
    restarted = Date.now();
    journey.start("wallet-service");
    await by(restarted + 60_000, "wallet-service is ready", async () => {
      await tally().catch(() => {});
      return journey.ready("wallet-service");
    });
    console.log(`  ready ${Date.now() - restarted} ms after docker start`);
    const stopped = seen.filter((s) => s.at >= killed);
    const stuck = stopped.find((s, i) => stopped.slice(i + 1).some((later) => later.at - s.at >= 1000 && later.run.told.paid === s.run.told.paid) && s.run.told.waiting > 0);
    expect(stuck, `the tally shows payments waiting: ${JSON.stringify(stopped.map((s) => [s.at - killed, s.run.told.paid, s.run.told.waiting]))}`).toBeTruthy();
    await by(restarted + 120_000, "and then going on", async () => (await tally()).told.paid > stuck!.run.told.paid);
  });

  await test.step("3. the rush is over", async () => {
    const run = await by(started + 180_000, "the run has ended", async () => {
      const run = await tally();
      return run.state === "done" || run.state === "failed" ? run : null;
    }, 500);
    console.log(`  over ${Math.round((Date.now() - started) / 1000)} s after pressing: ${JSON.stringify(run.told)}`);
    expect([run.state, run.told.waiting, run.told.givenUp], "every payment has an answer, and none was given up").toEqual(["done", 0, 0]);
    expect(run.told.failed, "answers that only a bug gives (demo-api.yaml)").toBe(0);
    const books = shopBooks(shop.handle);
    console.log(`  the shop: ${JSON.stringify(books)}`);
    expect(run.told.paid).toBeGreaterThan(0);
    expect(books, "told = movements = balance = what the customers lost").toEqual({ movements: run.told.paid, received: run.told.paid, keysUsedTwice: 0, balance: run.told.paid, customersLost: run.told.paid });
    expect(await shop.balance()).toBe(run.told.paid);
    await expect(page.getByTestId("crowd-run")).toHaveAttribute("data-state", "done", { timeout: Math.max(10_000, left(started + 180_000)) });
    await expect(page.getByTestId("told-paid")).toHaveAttribute("data-count", String(run.told.paid));
    await expect(page.getByTestId("crowd-ledger")).toHaveAttribute("data-agrees", "true");
  });

  await test.step("4. the shop pays its supplier with all it has", async () => {
    const all = await shop.balance();
    const wallet = new WalletPage(page);
    await actAs(page, shop);
    await wallet.open();
    await wallet.has(all);
    await wallet.send(supplier.handle, (all / 100).toFixed(2));
    await expect(page.getByTestId("send-said")).toContainText("Paid at");
    await wallet.has(0);
    expect([await shop.balance(), await supplier.balance()], "in one payment").toEqual([0, all]);
    expect(await supplier.movements()).toHaveLength(1);
  });
});
