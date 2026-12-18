import { setTimeout as sleep } from "node:timers/promises";
import { by, left } from "../support/api";
import { expect, test } from "../support/fixtures";
import { OutsidePage, WalletPage } from "../support/page";

// ACCEPTANCE.md J4. The bank goes quiet in the middle of a cash-out.

test("J4 the bank goes quiet in the middle of a cash-out", async ({ journey, world, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 5000), journey.person("Ben")]);
  const page = await openAs(ada);
  const wallet = new WalletPage(page);
  const outside = new OutsidePage(page);
  let first = "";
  let pressed = 0;
  let original: { body: any; key: string };

  await test.step("1. Quiet, and a cash-out of 20.00", async () => {
    await outside.open();
    await outside.set("quiet", true);
    await wallet.open();
    await wallet.fillFunding("cash-out", "20.00");
    const asked = page.waitForRequest((r) => r.url().endsWith("/api/cash-outs") && r.method() === "POST");
    pressed = await wallet.press("cash-out");
    first = await wallet.made("cash-out", left(pressed + 8000));
    await expect(page.getByTestId("outcome-status")).toHaveText("unconfirmed", { timeout: left(pressed + 8000) });
    await expect(page.getByTestId("outcome-explained")).toContainText("20.00 is on hold, we're asking the bank", { timeout: left(pressed + 8000) });
    console.log(`  unconfirmed ${Date.now() - pressed} ms after pressing`);
    const request = await asked;
    original = { body: request.postDataJSON(), key: request.headers()["idempotency-key"] };
    expect(await world.payouts(first), "the network already shows one payout").toHaveLength(1);
    expect(await ada.wallet()).toMatchObject({ balance: 3000, onHold: 2000 });
    await wallet.close();
    await wallet.has(3000);
    await expect(wallet.onHold).toHaveAttribute("data-amount", "2000");
  });

  await test.step("2. the held money can't be spent, and the same request is the same cash-out", async () => {
    const answered = page.waitForResponse("**/api/transfers");
    await wallet.send(ben.handle, "40.00");
    expect((await answered).status()).toBe(422);
    await expect(page.getByTestId("send-error-detail")).toHaveText("You have 30.00");
    await wallet.close();
    const again = await ada.send(ada.prepare("/api/cash-outs", original.body, original.key));
    expect(again.status()).toBe(200);
    expect((await again.json()).id).toBe(first);
    expect(await world.payouts(first), "still one payout").toHaveLength(1);
  });

  await test.step("3. the bank is back", async () => {
    await outside.open();
    await outside.set("quiet", false);
    const back = Date.now();
    expect(back - pressed, "at most 70 s after step 1").toBeLessThanOrEqual(70_000);
    const paid = await by(back + 60_000, "the cash-out is paid", async () => {
      const now = await ada.cashOutNow(first);
      return now.status === "paid" ? now : null;
    }, 500);
    console.log(`  paid ${Math.round((Date.now() - back) / 1000)} s after the bank was back`);
    expect(paid.learnedBy).toBe("lookup");
    expect(await world.payouts(first)).toHaveLength(1);
    expect(await ada.wallet()).toMatchObject({ balance: 3000, onHold: 0 });

    const before = { cashOut: { ...paid, facts: undefined }, movements: await ada.movements() };
    await outside.sendLostEvents();
    await by(Date.now() + 10_000, "the lost events have arrived", async () => {
      const { events } = await world.records(first);
      return events.length > 0 && events.every((e) => e.state === "delivered");
    });
    await sleep(5000); // the worker's next round (1 s) and its question (2 s)
    const after = await ada.cashOutNow(first);
    expect({ cashOut: { ...after, facts: undefined, nextCheckAt: before.cashOut.nextCheckAt }, movements: await ada.movements() }, "they change nothing").toEqual(before);
    expect(await ada.wallet()).toMatchObject({ balance: 3000, onHold: 0 });
    await page.goto(`/cash-outs/${first}`);
    await expect(page.getByTestId("story-status")).toHaveText("paid");
    await expect(page.getByTestId("learned-by")).toHaveAttribute("data-learned-by", "lookup");
  });

  await test.step("4. the bank says no to the next one", async () => {
    await outside.open();
    await outside.set("failNextPayout", true);
    await wallet.open();
    await wallet.fillFunding("cash-out", "10.00");
    const asked = await wallet.press("cash-out");
    const id = await wallet.made("cash-out");
    await expect(page.getByTestId("outcome-status")).toHaveText("given back", { timeout: left(asked + 10_000) });
    expect(await ada.wallet()).toMatchObject({ balance: 3000, onHold: 0 });
    await wallet.close();
    await wallet.has(3000);
    await expect(wallet.movements(id), "both movements are in the activity").toHaveCount(2);
    expect(await ada.story(id)).toEqual(["cash_out_hold", "cash_out_given_back"]);
  });

  await test.step("5. the bank has one and sends it back", async () => {
    await wallet.fillFunding("cash-out", "10.00");
    await wallet.press("cash-out");
    const id = await wallet.made("cash-out");
    await expect(page.getByTestId("outcome-status")).toHaveText("paid", { timeout: 15_000 });
    await wallet.close();
    await outside.open();
    await outside.show(id);
    const sentBack = Date.now();
    await outside.record("payout", id).getByTestId("send-back").click();
    await wallet.open();
    await expect(wallet.funding(id).getByTestId("funding-status")).toHaveText("returned by the bank", { timeout: left(sentBack + 10_000) });
    await wallet.has(3000);
    expect(await ada.wallet()).toMatchObject({ balance: 3000, onHold: 0 });
    await by(sentBack + 10_000, "Ada is notified", async () => (await ada.notifications()).some((n) => n.kind === "cash_out_returned"));
    expect(await ada.story(id)).toEqual(["cash_out_hold", "cash_out_paid", "cash_out_returned"]);
    await wallet.funding(id).getByRole("link").click();
    await expect(page.getByTestId("movement-entries"), "its three movements are all there").toHaveCount(3);
  });
});
