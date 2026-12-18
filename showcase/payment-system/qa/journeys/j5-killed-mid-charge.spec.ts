import { by, left } from "../support/api";
import { APPROVED } from "../support/cards";
import { openPayment } from "../support/dashboard";
import { expect, test } from "../support/fixtures";
import { PAID, UNKNOWN } from "../support/shop";

// ACCEPTANCE.md J5. payment-service is killed in the middle of a charge. Triggered from outside.

test("J5 payment-service is killed in the middle of a charge", async ({ demo, operator, merchant, journey, shop, openAs }) => {
  test.setTimeout(10 * 60_000);
  const dashboard = await openAs("demo");
  const payment = await shop.open();
  let pressed = 0;

  await test.step("1. killed after the network approved, before we heard", async () => {
    await operator.post("/api/demo/network/faults", { kind: "lose_answer" });
    pressed = await shop.pay(APPROVED);
    await by(pressed + 5_000, "the network shows the approval", async () => (await operator.approvals(payment)) === 1, 50);
    journey.kill("payment-service");
    const killed = Date.now() - pressed;
    expect(killed, "killed no later than 5 s after pressing Pay").toBeLessThanOrEqual(5_000);
    console.log(`  killed ${killed} ms after Pay`);
  });

  await test.step("2. started again at once", async () => {
    const started = Date.now();
    journey.start("payment-service");
    await expect(shop.result, "the shop doesn't know either").toHaveText(UNKNOWN, { timeout: 30_000 });
    await by(started + 60_000, "payment-service is ready", () => journey.ready("payment-service"));
    const sincePay = Date.now() - pressed;
    console.log(`  ready ${Date.now() - started} ms after docker start, ${sincePay} ms after Pay`);
    if (sincePay <= 55_000) {
      const p = await demo.payment(payment);
      expect([p.status, p.transactions.map((t: any) => t.status)]).toEqual(["processing", ["pending"]]);
    } else test.info().annotations.push({ type: "skipped check", description: "ready later than 55 s after Pay: the sweeper may have run" });
  });

  await test.step("3. it settles by itself", async () => {
    const settled = await by(pressed + 180_000, "succeeded", async () => {
      const p = await demo.payment(payment);
      return p.status === "succeeded" ? p : null;
    }, 1000);
    console.log(`  succeeded ${Math.round((Date.now() - pressed) / 1000)} s after Pay`);
    expect(settled.transactions.map((t: any) => [t.status, t.resolvedBy])).toEqual([["succeeded", "inquiry"]]);
    await expect(shop.result).toHaveText(PAID, { timeout: left(pressed + 180_000) });
    const attempt = await by(Date.now() + 10_000, "the whole history", async () => {
      const changes = (await demo.history(payment)).filter((c) => c.startsWith("transaction "));
      return changes.length >= 3 ? changes : null;
    });
    expect(attempt).toEqual(["transaction pending", "transaction unknown", "transaction succeeded"]);
    expect(await operator.approvals(payment)).toBe(1);
    await openPayment(dashboard, payment);
    await expect(dashboard.getByTestId("attempt-settled-by")).toHaveText("inquiry");
  });

  await test.step("4. the shop's own charge, sent again", async () => {
    const [original] = (await operator.get(`/api/demo/shop/charges?paymentIntent=${payment}`)).items;
    expect(original.path).toBe(`/v1/payment-intents/${payment}/transactions`);
    const again = await merchant.call(original.method, original.path, original.body, original.idempotencyKey);
    expect([again.status, again.body.status]).toEqual([201, "succeeded"]);
    expect(again.body.id).toBe((await demo.payment(payment)).transactions[0].id);
    expect(await operator.approvals(payment)).toBe(1);
  });
});
