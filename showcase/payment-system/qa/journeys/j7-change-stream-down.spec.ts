import { by, left } from "../support/api";
import { APPROVED } from "../support/cards";
import { FIVE_CHANGES, openPayment } from "../support/dashboard";
import { expect, test } from "../support/fixtures";
import { checkedId, sql } from "../support/stack";

// ACCEPTANCE.md J7. The change stream is down; payments aren't. Triggered from outside.

test("J7 the change stream is down; payments aren't", async ({ demo, operator, merchant, journey, openAs }) => {
  test.setTimeout(15 * 60_000);
  const page = await openAs("demo");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("change-stream-state")).toHaveText("streaming", { timeout: 30_000 });
  const amounts = [1010, 1020, 1030, 1040, 1050, 1060];
  const payments: string[] = [];
  let before = 0;

  await test.step("1. Kafka Connect is killed, and five payments succeed", async () => {
    before = await demo.balance();
    const killed = Date.now();
    journey.kill("connect");
    for (const amount of amounts.slice(0, 5)) payments.push(journey.payment((await merchant.pay(amount, "J7", APPROVED)).payment));
    await expect(page.getByTestId("change-stream-state")).toHaveText("down", { timeout: left(killed + 20_000) });
    await expect(page.getByTestId("fact-stream-behind")).toBeVisible();
    for (const payment of payments) expect(await demo.history(payment)).toEqual([]);
    await openPayment(page, payments[0]);
    await expect(page.getByTestId("history-waiting")).toContainText("Not arrived yet");
  });

  await test.step("2. payment-service restarts without it, and a sixth succeeds", async () => {
    journey.kill("payment-service");
    const started = Date.now();
    journey.start("payment-service");
    await by(started + 60_000, "payment-service is ready", () => journey.ready("payment-service"));
    console.log(`  ready ${Date.now() - started} ms after docker start`);
    payments.push(journey.payment((await merchant.pay(amounts[5], "J7", APPROVED)).payment));
  });

  await test.step("3. Kafka Connect is back, and nothing is missing", async () => {
    const started = Date.now();
    journey.start("connect");
    await by(started + 180_000, "six histories with their five changes in order", async () => {
      for (const payment of payments) if ((await demo.history(payment)).join() !== FIVE_CHANGES.join()) return false;
      return true;
    }, 1000);
    const total = amounts.reduce((a, b) => a + b, 0);
    await by(started + 180_000, "the balance has grown by exactly the six amounts", async () => (await demo.balance()) === before + total);
    console.log(`  caught up ${Math.round((Date.now() - started) / 1000)} s after docker start`);
    for (const payment of payments) {
      const told = await by(started + 180_000, `the shop heard that ${payment} succeeded`, async () => {
        const events = (await operator.shopWebhooks(payment)).filter((w) => w.type === "payment_intent.succeeded");
        return events.length ? events : null;
      });
      expect(new Set(told.map((w) => w.eventId)).size).toBe(1);
    }
  });

  await test.step("4. a change no service made is in the history too", async () => {
    const payment = journey.payment(await merchant.createPayment(1070, "J7 canceled in psql"));
    sql("payments", `UPDATE payment_intents SET status = 'canceled', updated_at = now() WHERE id = '${checkedId(payment)}' AND status = 'requires_payment_method'`);
    const changed = Date.now();
    await by(changed + 10_000, "canceled, in the history", async () =>
      (await demo.history(payment)).join() === ["payment_intent requires_payment_method", "payment_intent canceled"].join());
    await openPayment(page, payment);
    await expect(page.getByTestId("history-row").last()).toContainText("canceled");
  });
});
