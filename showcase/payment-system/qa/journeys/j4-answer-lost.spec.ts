import { by, left } from "../support/api";
import { APPROVED } from "../support/cards";
import { openPayment } from "../support/dashboard";
import { expect, test } from "../support/fixtures";
import { DECLINED_MESSAGE, PAID, UNKNOWN } from "../support/shop";
import { attemptTraceId, trace } from "../support/stack";

// ACCEPTANCE.md J4. The network's answer is lost.

test("J4 the network's answer is lost", async ({ demo, operator, merchant, shop, openAs }) => {
  const dashboard = await openAs("demo");
  const world = await openAs("operator");
  await world.getByTestId("nav-outside").click();
  const payment = await shop.open();
  let pressed = 0;

  await test.step("1. the answer is lost: nobody knows, and the shop says so", async () => {
    await world.getByTestId("lose-answer").click();
    await expect(world.getByTestId("fault-waiting")).toHaveText(["lose the answer"]);
    pressed = await shop.pay(APPROVED);
    await expect(shop.result).toHaveText(UNKNOWN, { timeout: left(pressed + 12_000) });
    const now = await demo.payment(payment);
    expect([now.status, now.transactions.map((t: any) => t.status)]).toEqual(["processing", ["unknown"]]);
    expect(await operator.approvals(payment)).toBe(1);
    await openPayment(dashboard, payment);
    await expect(dashboard.getByTestId("details-status")).toHaveText("processing", { timeout: 2000 });
    await expect(dashboard.getByTestId("attempt-status")).toHaveText(["unknown"], { timeout: 2000 });
  });

  await test.step("2. it can't be charged again meanwhile", async () => {
    const again = await merchant.charge(payment, await merchant.token(APPROVED));
    expect([again.status, again.body.code, again.body.paymentStatus]).toEqual([409, "payment-not-awaiting-card", "processing"]);
    expect((await operator.network(payment)).items).toHaveLength(1);
  });

  await test.step("3. the inquiry settles it", async () => {
    const settled = await by(pressed + 40_000, "succeeded", async () => {
      const p = await demo.payment(payment);
      return p.status === "succeeded" ? p : null;
    });
    await expect(shop.result).toHaveText(PAID, { timeout: left(pressed + 40_000) });
    expect(settled.transactions.map((t: any) => [t.status, t.resolvedBy])).toEqual([["succeeded", "inquiry"]]);
    expect(await operator.approvals(payment)).toBe(1);
    await expect(dashboard.getByTestId("details-status")).toHaveText("succeeded");
    await expect(dashboard.getByTestId("attempt-settled-by")).toHaveText("inquiry");
    const id = attemptTraceId(settled.transactions[0].id);
    await by(Date.now() + 30_000, "the attempt's trace includes the inquiry at the network", async () =>
      (await trace(id))?.spans.some((s) => s.service === "card-network" && /\/inquiries\//.test([s.name, ...Object.values(s.attributes)].join(" "))), 1000);
  });

  await test.step("4. the request is lost: nothing was charged, and the customer may try again", async () => {
    const second = await shop.newOrder();
    await world.getByTestId("lose-request").click();
    await expect(world.getByTestId("fault-waiting")).toHaveText(["lose the request"]);
    const start = await shop.pay(APPROVED);
    await by(start + 40_000, "awaiting card again", async () => {
      const p = await demo.payment(second);
      return p.status === "requires_payment_method" && p.transactions.length === 1;
    });
    await expect(shop.result).toHaveText(DECLINED_MESSAGE, { timeout: left(start + 40_000) });
    expect(await operator.approvals(second)).toBe(0);
    await shop.pay(APPROVED);
    await expect(shop.result).toHaveText(PAID);
    expect(await operator.approvals(second)).toBe(1);
  });
});
