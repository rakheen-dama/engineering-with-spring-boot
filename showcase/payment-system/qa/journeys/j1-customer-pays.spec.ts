import { by, left } from "../support/api";
import { FIVE_CHANGES, openPayment, paymentRow, signInAs } from "../support/dashboard";
import { APPROVED, DECLINED } from "../support/cards";
import { expect, test } from "../support/fixtures";
import { DECLINED_MESSAGE, PAID } from "../support/shop";

// ACCEPTANCE.md J1. A customer pays, and the shop hears about it.

test("J1 a customer pays, and the shop hears about it", async ({ demo, other, operator, shop, openAs }) => {
  const dashboard = await openAs("demo");
  const world = await openAs("operator");
  let first = "";
  let second = "";

  await test.step("1. pay with the approving card", async () => {
    first = await shop.open();
    const { amount, currency } = await demo.payment(first);
    const balance = await demo.balance(currency);
    const pressed = await shop.pay(APPROVED);
    await expect(shop.result).toHaveText(PAID, { timeout: left(pressed + 5_000) });

    // The history, the shop's webhooks and the balance, each within 10 s of pressing Pay: asked at the same time.
    const ten = pressed + 10_000;
    await Promise.all([
      by(ten, "5 changes, ending in succeeded", async () => (await demo.history(first)).join() === FIVE_CHANGES.join()),
      by(ten, "both webhooks at the shop", async () => (await operator.shopWebhooks(first)).length >= 2),
      by(ten, "the balance has grown by exactly the amount", async () => (await demo.balance(currency)) === balance + amount),
    ]);
    const received = await operator.shopWebhooks(first);
    expect(received.map((w) => w.type).sort()).toEqual(["payment_intent.processing", "payment_intent.succeeded"]);
    expect(received.every((w) => w.verified && !w.repeat)).toBe(true);
    expect(await operator.approvals(first)).toBe(1);

    await openPayment(dashboard, first);
    await expect(paymentRow(dashboard, first)).toHaveAttribute("data-status", "succeeded");
    await expect(dashboard.getByTestId("details-status")).toHaveText("succeeded");
    await expect(dashboard.getByTestId("attempt-status")).toHaveText(["succeeded"]);
    await expect(dashboard.getByTestId("attempt-card")).toContainText("4242");
    await expect(dashboard.getByTestId("history-row")).toHaveCount(5);
    await expect(dashboard.getByTestId("history-row").last()).toContainText("succeeded");
  });

  await test.step("2. a new order: declined, then paid", async () => {
    second = await shop.newOrder();
    await shop.pay(DECLINED);
    await expect(shop.result).toHaveText(DECLINED_MESSAGE);
    await openPayment(dashboard, second);
    await expect(dashboard.getByTestId("details-status")).toHaveText("awaiting card");
    await shop.pay(APPROVED);
    await expect(shop.result).toHaveText(PAID);
    await openPayment(dashboard, second);
    await expect(dashboard.getByTestId("attempt-status")).toHaveText(["failed (card_declined)", "succeeded"]);
    expect(await operator.approvals(second)).toBe(1);
  });

  await test.step("3. another merchant sees neither", async () => {
    await signInAs(dashboard, "other");
    await expect(dashboard.getByTestId("signed-in-as")).toContainText("Other Prints");
    const theirs = (await other.all("/api/payments")).map((p) => p.id);
    for (const payment of [first, second]) {
      expect(theirs).not.toContain(payment);
      expect((await other.call("GET", `/api/payments/${payment}`)).status()).toBe(404);
      await dashboard.goto(`/#/payments?id=${payment}`);
      await expect(dashboard.getByTestId("payment-details").getByTestId("error-banner")).toContainText("404");
      await expect(paymentRow(dashboard, payment)).toHaveCount(0);
    }
  });

  await test.step("4. the shop's webhooks answer 503 for a while", async () => {
    await world.getByTestId("nav-outside").click();
    await world.getByTestId("shop-unavailable").check();
    await expect.poll(async () => (await operator.get("/api/demo/shop/webhook-mode")).mode).toBe("unavailable");
    const payment = await shop.newOrder();
    const pressed = await shop.pay(APPROVED);
    await by(pressed + 5_000, "succeeded, although the shop can't be told", async () => (await demo.payment(payment)).status === "succeeded");

    await shop.page.waitForTimeout(left(pressed + 20_000)); // "wait 20 s" is the step
    const waiting = (await demo.get(`/api/payments/${payment}/webhooks`)).items;
    expect(waiting).toHaveLength(2);
    for (const d of waiting) {
      expect(d.status).toBe("pending");
      expect(d.attempts, "the delivery log shows retries").toBeGreaterThanOrEqual(2);
    }
    await signInAs(dashboard, "demo");
    await dashboard.goto("/#/developers");
    const rows = dashboard.locator(`[data-testid="delivery-row"][data-payment-id="${payment}"]`);
    await expect(rows.getByTestId("delivery-status")).toHaveText(["retrying", "retrying"]);

    await world.getByTestId("shop-normal").check();
    const repaired = Date.now();
    await by(repaired + 60_000, "both delivered", async () => (await demo.get(`/api/payments/${payment}/webhooks`)).items.every((d: any) => d.status === "delivered"), 500);
    const ids = new Map<string, Set<string>>();
    for (const w of await operator.shopWebhooks(payment)) ids.set(w.type, (ids.get(w.type) ?? new Set()).add(w.eventId));
    expect([...ids].map(([type, set]) => [type, set.size]).sort()).toEqual([["payment_intent.processing", 1], ["payment_intent.succeeded", 1]]);
    await dashboard.getByTestId("deliveries-refresh").click();
    await expect(rows.getByTestId("delivery-status")).toHaveText(["delivered", "delivered"]);
  });
});
