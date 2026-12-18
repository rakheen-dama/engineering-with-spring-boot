import { by, left } from "../support/api";
import { expect, test } from "../support/fixtures";
import { OutsidePage, WalletPage } from "../support/page";

// ACCEPTANCE.md J5. funding-service is killed in the middle of a cash-out. Triggered from outside.

test("J5 funding-service is killed in the middle of a cash-out", async ({ journey, world, openAs }) => {
  test.setTimeout(7 * 60_000);
  const [ada, ben] = await Promise.all([journey.person("Ada", 5000), journey.person("Ben")]);
  const page = await openAs(ada);
  const wallet = new WalletPage(page);
  const outside = new OutsidePage(page);
  let id = "";
  let original: { body: any; key: string };

  await test.step("1. killed as soon as the network shows the payout", async () => {
    await outside.open();
    await outside.set("quiet", true);
    await wallet.open();
    await wallet.fillFunding("cash-out", "20.00");
    const known = new Set((await world.records()).payouts.map((p) => p.id));
    const asked = page.waitForRequest((r) => r.url().endsWith("/api/cash-outs") && r.method() === "POST");
    const pressed = await wallet.press("cash-out");
    const payout = await by(pressed + 3000, "the network shows the payout", async () => (await world.records()).payouts.find((p) => !known.has(p.id)), 50);
    journey.kill("funding-service");
    const killed = Date.now() - pressed;
    console.log(`  killed ${killed} ms after pressing`);
    expect(killed, "no later than 3 s after pressing").toBeLessThanOrEqual(3000);
    id = payout.reference;
    const request = await asked;
    original = { body: request.postDataJSON(), key: request.headers()["idempotency-key"] };
    expect(payout.amount).toBe(2000);

    await expect(page.getByTestId("cash-out-unanswered")).toContainText("We didn't get an answer", { timeout: 30_000 });
    expect(await ada.balance()).toBe(3000);
    await wallet.close();
    await wallet.has(3000);
    await wallet.send(ben.handle, "5.00");
    await expect(page.getByTestId("send-said")).toContainText("Paid at");
    await wallet.close();
    expect([await ada.balance(), await ben.balance()]).toEqual([2500, 500]);
  });

  await test.step("2. the bank is back, and so is funding-service", async () => {
    await world.set({ quiet: false });
    const started = Date.now();
    journey.start("funding-service");
    await by(started + 60_000, "funding-service is ready", () => journey.ready("funding-service"));
    console.log(`  ready ${Date.now() - started} ms after docker start`);
    await by(started + 120_000, "the cash-out is paid by itself", async () => (await ada.cashOutNow(id)).status === "paid", 1000);
    console.log(`  paid ${Math.round((Date.now() - started) / 1000)} s after docker start`);
    expect(await world.payouts(id), "one payout").toHaveLength(1);
    expect(await ada.wallet()).toMatchObject({ balance: 2500, onHold: 0 });
    await expect(wallet.funding(id), "and the page shows it by itself").toHaveAttribute("data-status", "paid", { timeout: Math.max(10_000, left(started + 120_000)) });
  });

  await test.step("3. the original request again, with its key", async () => {
    const again = await ada.send(ada.prepare("/api/cash-outs", original.body, original.key));
    expect(again.status()).toBe(200);
    expect(await again.json()).toMatchObject({ id, status: "paid", amount: 2000 });
    expect(await world.payouts(id), "still one payout").toHaveLength(1);
    expect(await ada.balance()).toBe(2500);
    await page.getByTestId("cash-out-resume").click();
    await page.getByTestId("cash-out-submit").click();
    await expect(page.getByTestId("repeated"), "the page's own Send again says the same").toContainText("not a second one");
    await expect(wallet.outcome).toHaveAttribute("data-id", id);
    expect(await ada.story(id)).toEqual(["cash_out_hold", "cash_out_paid"]);
  });
});
