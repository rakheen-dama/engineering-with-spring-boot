import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { addRule, connectDemoMerchant, createOrder, deliveriesOf, freshStart, open, openHook, requests } from "../support/hookline";
import { service } from "../support/infra";

// ACCEPTANCE.md J5. delivery-service dies mid-delivery: delivered twice, booked once. The failure comes from
// outside: docker kill (SIGKILL), or deleting the pod on k3d.

test("J5 delivery-service dies mid-delivery", async ({ page, request }) => {
  test.setTimeout(5 * 60_000);
  const api = new Api(request);
  const delivery = service("webhooks", "delivery-service");
  await freshStart(api);
  await connectDemoMerchant(page, api, "acct_demo", "shop");
  let order = "";
  let webhookId = "";

  try {
    await test.step("1. Hold order.paid; create (2500) and pay", async () => {
      await addRule(page, "shop", { action: "hold", type: "order.paid" });
      order = await createOrder(api, "acct_demo", 2500);
      await api.post(`/api/accounts/acct_demo/orders/${order}/pay`);
      await openHook(page, "shop");
      await expect(page.getByTestId("held-count")).toHaveText("1", { timeout: 5_000 });
      webhookId = (await api.get("/api/demo-merchant/hooks/shop")).held[0].webhookId;
    });

    await test.step("2. Kill delivery-service, then release the held request", async () => {
      // Within the attempt's 10 s timeout: the worker is still waiting for the answer when it dies.
      delivery.kill();
      await page.getByTestId("release").click();
    });
  } finally {
    await test.step("3. Start it again", async () => {
      delivery.start();
    });
  }

  await test.step("delivered twice, booked once", async () => {
    const paid = await eventually(async () => {
      const r = (await requests(api, "shop")).filter((x) => x.type === "order.paid");
      return r.length >= 2 ? r : undefined;
    }, 45_000, "a second order.paid request");
    const sorted = [...paid].sort((a, b) => a.id - b.id);
    expect(sorted.map((r) => r.webhookId)).toEqual([webhookId, webhookId]);
    expect(sorted.map((r) => r.verdict)).toEqual(["applied", "duplicate"]);
    const revenue = await api.get("/api/demo-merchant/accounts/acct_demo/revenue");
    expect(revenue.entries.filter((e: any) => e.orderId === order).map((e: any) => e.amountCents)).toEqual([2500]);

    const d = (await deliveriesOf(api, "acct_demo", `subject=${order}&eventType=order.paid`))[0];
    expect(d.status).toBe("DELIVERED");
    const detail = await api.get(`/api/accounts/acct_demo/deliveries/${d.id}`);
    expect(detail.delivery.attempts).toBe(2);
    expect(detail.timeline.map((t: any) => [t.attempt, t.kind, t.result?.statusCode ?? null])).toEqual([
      [1, "NO_RESULT", null],
      [2, "RESULT", 200],
    ]);

    await open(page, "deliveries", "acct_demo");
    await page.locator(`[data-testid="delivery-row"][data-delivery-id="${d.id}"]`).click();
    await expect(page.getByTestId("detail-attempts")).toHaveText("2 of 8");
    const entries = page.getByTestId("timeline-entry");
    await expect(entries.nth(0)).toContainText("no result recorded");
    await expect(entries.nth(0)).toContainText("the worker stopped; its lease expired");
    await expect(entries.nth(1)).toContainText("HTTP 200");
  });
});
