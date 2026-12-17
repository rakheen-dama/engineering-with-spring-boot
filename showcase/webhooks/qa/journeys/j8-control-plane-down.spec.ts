import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { connectDemoMerchant, createOrder, deliveriesOf, freshStart, open } from "../support/hookline";
import { service } from "../support/infra";

// ACCEPTANCE.md J8. The control plane is down: deliveries continue. The failure comes from outside.

test("J8 control plane down, deliveries continue", async ({ page, request }) => {
  test.setTimeout(4 * 60_000);
  const api = new Api(request);
  const subscriptions = service("webhooks", "subscription-service");
  await freshStart(api);
  const endpoint = await connectDemoMerchant(page, api, "acct_demo", "shop");
  const before = (await api.get<any[]>("/api/accounts/acct_demo/endpoints")).map((e) => [e.id, e.status]);

  subscriptions.stop();
  try {
    await test.step("2. Endpoints shows the 502 ProblemDetail, the page stays up", async () => {
      await open(page, "endpoints", "acct_demo");
      await expect(page.getByTestId("error-banner")).toContainText("502");
      await expect(page.getByTestId("error-banner-detail")).toHaveText("subscription-service unavailable");
      await expect(page.getByTestId("nav-deliveries")).toBeVisible();
      await page.getByTestId("behind-the-scenes-toggle").click();
      const failed = page.getByTestId("request-log-row").filter({ hasText: "/api/accounts/acct_demo/endpoints" }).filter({ hasText: "502" }).first();
      await expect(failed).toBeVisible();
      await expect(failed.getByTestId("trace-link")).toBeVisible();
    });

    await test.step("3. 5 orders, all delivered within 10 s", async () => {
      const orders: string[] = [];
      for (let i = 0; i < 5; i++) orders.push(await createOrder(api, "acct_demo", 8100 + i));
      const started = Date.now();
      await eventually(async () => {
        let n = 0;
        for (const o of orders) n += (await deliveriesOf(api, "acct_demo", `subject=${o}&endpointId=${endpoint}&status=DELIVERED`)).length;
        return n === 5;
      }, 10_000, "5 delivered");
      expect(Date.now() - started).toBeLessThanOrEqual(10_000);
    });
  } finally {
    subscriptions.start();
  }

  await test.step("4. Back within 60 s, unchanged", async () => {
    const after = await eventually(async () => {
      const r = await api.call("GET", "/api/accounts/acct_demo/endpoints");
      return r.ok() ? ((await r.json()) as any[]).map((e) => [e.id, e.status]) : undefined;
    }, 60_000, "subscription-service answers again");
    expect(after).toEqual(before);
    await open(page, "endpoints", "acct_demo");
    await expect(page.getByTestId("endpoint-row")).toHaveCount(before.length);
    await expect(page.getByTestId("error-banner")).toHaveCount(0, { timeout: 5_000 });
  });
});
