import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { addRule, clearRules, connectDemoMerchant, createOrder, deliveriesOf, freshStart, health, open, requests } from "../support/hookline";

// ACCEPTANCE.md J4. A dead letter, replayed; then an endpoint that answers 410.

test("J4 a dead letter, replayed", async ({ page, request }) => {
  test.setTimeout(8 * 60_000);
  const api = new Api(request);
  await freshStart(api);
  const endpoint = await connectDemoMerchant(page, api, "acct_demo", "shop");
  let order = "";
  let paid: any;

  await test.step("1. Created is delivered; then shop fails with 500 and the order is paid", async () => {
    order = await createOrder(api, "acct_demo", 3100);
    await eventually(async () => (await deliveriesOf(api, "acct_demo", `subject=${order}&status=DELIVERED`)).length === 1, 10_000, "order.created delivered");
    await addRule(page, "shop", { action: "fail", status: 500 });
    await api.post(`/api/accounts/acct_demo/orders/${order}/pay`);
  });

  await test.step("2. Dead after exactly 8 attempts, within 4 min", async () => {
    paid = await eventually(async () => (await deliveriesOf(api, "acct_demo", `subject=${order}&eventType=order.paid&status=DEAD`))[0], 4 * 60_000, "order.paid dead");
    expect(paid.attempts).toBe(8);
    await open(page, "dead-letters", "acct_demo");
    const row = page.locator(`[data-testid="dead-letter-row"][data-delivery-id="${paid.id}"]`);
    await expect(row.getByTestId("dead-letter-reason")).toHaveText("HTTP 500");
    const failed = (await requests(api, "shop")).filter((r) => r.type === "order.paid");
    expect(failed).toHaveLength(8);
    expect(failed.every((r) => r.verdict === "failed on purpose")).toBeTruthy();
  });

  await test.step("3. Clear the rule and replay: delivered, booked once", async () => {
    await clearRules(page, "shop");
    await open(page, "dead-letters", "acct_demo");
    const replayed = page.waitForResponse((r) => r.url().includes(`/deliveries/${paid.id}/replay`));
    await page.locator(`[data-testid="dead-letter-row"][data-delivery-id="${paid.id}"]`).getByTestId("replay").click();
    expect((await replayed).status()).toBe(202);
    await eventually(async () => (await api.get(`/api/accounts/acct_demo/deliveries/${paid.id}`)).delivery.status === "DELIVERED", 35_000, "delivered after replay");
    const detail = await api.get(`/api/accounts/acct_demo/deliveries/${paid.id}`);
    const results = detail.timeline.filter((t: any) => t.kind === "RESULT");
    expect(results.slice(0, 8).map((t: any) => t.result.statusCode)).toEqual(Array(8).fill(500));
    expect(results[8]).toMatchObject({ run: 2, attempt: 1 });
    expect(results[8].result.statusCode).toBe(200);
    const revenue = await api.get("/api/demo-merchant/accounts/acct_demo/revenue");
    expect(revenue.entries.filter((e: any) => e.orderId === order)).toHaveLength(1);
  });

  await test.step("4. 410 once: dead, gone, no replay, nothing more", async () => {
    await addRule(page, "shop", { action: "fail", status: 410, times: 1 });
    const next = await createOrder(api, "acct_demo", 3200);
    const dead = await eventually(async () => (await deliveriesOf(api, "acct_demo", `subject=${next}&status=DEAD`))[0], 15_000, "410 makes it dead");
    await eventually(async () => (await health(api, "acct_demo", endpoint))?.state === "GONE", 5_000, "gone");
    await open(page, "endpoints", "acct_demo");
    await expect(page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${endpoint}"]`).getByTestId("endpoint-health")).toHaveText("Gone (answered 410)");
    await open(page, "dead-letters", "acct_demo");
    await expect(page.locator(`[data-testid="dead-letter-row"][data-delivery-id="${dead.id}"]`).getByTestId("replay")).toBeDisabled();
    expect((await api.call("POST", `/api/accounts/acct_demo/deliveries/${dead.id}/replay`)).status()).toBe(409);
    const after = await createOrder(api, "acct_demo", 3300);
    await page.waitForTimeout(3_000);
    expect(await deliveriesOf(api, "acct_demo", `subject=${after}&endpointId=${endpoint}`)).toHaveLength(0);
  });
});
