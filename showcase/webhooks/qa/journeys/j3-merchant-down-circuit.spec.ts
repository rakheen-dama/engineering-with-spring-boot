import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { addRule, clearRules, connectDemoMerchant, createOrder, deliveriesOf, freshStart, health, open, requests } from "../support/hookline";

// ACCEPTANCE.md J3. The merchant's server goes down: retries, then the circuit, then recovery.

test("J3 merchant down: retries, circuit, recovery", async ({ page, request }) => {
  test.setTimeout(6 * 60_000);
  const api = new Api(request);
  await freshStart(api);
  const endpoint = await connectDemoMerchant(page, api, "acct_demo", "shop");
  const revenueBefore = (await api.get("/api/demo-merchant/accounts/acct_demo/revenue")).count;

  await test.step("1. shop fails with 503, always", async () => {
    await addRule(page, "shop", { action: "fail", status: 503 });
  });
  const firstFailure = Date.now();
  const orders: string[] = [];

  await test.step("2. 10 orders, one per second: retries, then the circuit opens", async () => {
    for (let i = 0; i < 10; i++) {
      orders.push(await createOrder(api, "acct_demo", 1000 + i));
      await page.waitForTimeout(1_000);
    }
    await open(page, "deliveries", "acct_demo");
    await expect(page.locator('[data-testid="delivery-row"][data-status="PENDING"]').first()).toBeVisible();
    const retrying = await deliveriesOf(api, "acct_demo", `endpointId=${endpoint}&status=PENDING`);
    expect(retrying.some((d) => d.attempts > 1 && d.nextAttemptAt)).toBeTruthy();
    await eventually(async () => (await health(api, "acct_demo", endpoint))?.state === "OPEN", 30_000 - (Date.now() - firstFailure), "circuit open within 30 s");
    await open(page, "endpoints", "acct_demo");
    await expect(page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${endpoint}"]`).getByTestId("endpoint-health")).toContainText("Circuit open");
  });

  await test.step("3. Outage held for 60 s: few requests, nothing dead", async () => {
    await page.waitForTimeout(60_000);
    const during = (await requests(api, "shop")).filter((r) => r.type === "order.created");
    expect(during.length).toBeLessThanOrEqual(12);
    expect(await deliveriesOf(api, "acct_demo", `endpointId=${endpoint}&status=DEAD`)).toHaveLength(0);
  });

  await test.step("4. Recovery: all 10 delivered within 40 s", async () => {
    await clearRules(page, "shop");
    const cleared = Date.now();
    await eventually(async () => (await deliveriesOf(api, "acct_demo", `endpointId=${endpoint}&status=DELIVERED&eventType=order.created`)).length === 10, 40_000, "10 delivered");
    expect(Date.now() - cleared).toBeLessThanOrEqual(40_000);
    await eventually(async () => (await health(api, "acct_demo", endpoint))?.state === "HEALTHY", 5_000, "healthy");
    await open(page, "endpoints", "acct_demo");
    await expect(page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${endpoint}"]`).getByTestId("endpoint-health")).toHaveText("Healthy");
    expect((await api.get("/api/demo-merchant/accounts/acct_demo/revenue")).count).toBe(revenueBefore);
  });
});
