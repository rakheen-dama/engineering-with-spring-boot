import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { addRule, connectDemoMerchant, createOrder, deliveriesOf, freshStart, open, openHook, requests } from "../support/hookline";

// ACCEPTANCE.md J6. Events arrive out of order: the merchant's copy stays right.

test("J6 out-of-order events", async ({ page, request }) => {
  const api = new Api(request);
  await freshStart(api);
  await connectDemoMerchant(page, api, "acct_demo", "shop");
  await addRule(page, "shop", { action: "fail", status: 503, times: 1, type: "order.paid", retryAfter: 5 });

  const started = Date.now();
  const order = await createOrder(api, "acct_demo", 6100);
  await api.post(`/api/accounts/acct_demo/orders/${order}/pay`);
  await api.post(`/api/accounts/acct_demo/orders/${order}/ship`);
  expect(Date.now() - started).toBeLessThan(3_000);

  const paid = await eventually(async () => {
    const r = (await requests(api, "shop")).filter((x) => x.type === "order.paid" && x.status === 200);
    return r[0];
  }, 30_000, "the order.paid retry");
  const shipped = (await requests(api, "shop")).find((x) => x.type === "order.shipped");
  expect(shipped, "order.shipped arrived").toBeTruthy();
  expect(shipped.id).toBeLessThan(paid.id);                       // logged earlier: it arrived first
  expect(paid.verdict).toBe("applied: payment booked, status older than stored (kept v3)");

  const mirror = await api.get(`/api/demo-merchant/accounts/acct_demo/orders/${order}`);
  expect([mirror.status, mirror.version]).toEqual(["SHIPPED", 3]);
  const revenue = await api.get("/api/demo-merchant/accounts/acct_demo/revenue");
  expect(revenue.entries.filter((e: any) => e.orderId === order)).toHaveLength(1);

  const d = (await deliveriesOf(api, "acct_demo", `subject=${order}&eventType=order.paid`))[0];
  const detail = await api.get(`/api/accounts/acct_demo/deliveries/${d.id}`);
  const [first, second] = detail.attempts;
  expect([first.statusCode, second.statusCode]).toEqual([503, 200]);
  expect(new Date(second.startedAt).getTime() - new Date(first.startedAt).getTime()).toBeGreaterThanOrEqual(4_900);

  await openHook(page, "shop");
  await expect(page.locator(`[data-testid="received-row"][data-type="order.paid"][data-verdict^="applied"]`)).toContainText("status older than stored");
  await open(page, "deliveries", "acct_demo");
  void eventually;
});
