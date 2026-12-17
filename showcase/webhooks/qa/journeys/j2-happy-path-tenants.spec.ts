import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { connectDemoMerchant, deliveriesOf, freshStart, open, requests } from "../support/hookline";

// ACCEPTANCE.md J2. Happy path, and tenants stay apart.

test("J2 happy path, and tenants stay apart", async ({ page, request }) => {
  const api = new Api(request);
  await freshStart(api);

  await test.step("1. acct_demo -> shop, acct_other -> other", async () => {
    await connectDemoMerchant(page, api, "acct_demo", "shop");
    await connectDemoMerchant(page, api, "acct_other", "other");
  });

  let order = "";
  let createTrace = "";
  await test.step("2. Create (4200), pay, ship on Store", async () => {
    await open(page, "store", "acct_demo");
    await page.getByTestId("order-amount").fill("4200");
    const created = page.waitForResponse((r) => r.url().endsWith("/api/accounts/acct_demo/orders") && r.request().method() === "POST");
    await page.getByTestId("create-order").click();
    const response = await created;
    order = (await response.json()).id;
    createTrace = response.headers()["x-trace-id"];
    const row = page.locator(`[data-testid="order-row"][data-order-id="${order}"]`);
    await row.getByTestId("pay-order").click();
    await expect(row).toHaveAttribute("data-status", "PAID");
    await row.getByTestId("ship-order").click();
    await expect(row).toHaveAttribute("data-status", "SHIPPED");

    await row.getByTestId("order-deliveries").click();
    const rows = page.getByTestId("delivery-row");
    await expect(rows).toHaveCount(3, { timeout: 5_000 });
    for (const type of ["order.created", "order.paid", "order.shipped"]) {
      const r = page.locator(`[data-testid="delivery-row"][data-event-type="${type}"]`);
      await expect(r).toHaveAttribute("data-status", "DELIVERED", { timeout: 5_000 });
      await expect(r).toHaveAttribute("data-attempts", "1");
    }
    const deliveries = await deliveriesOf(api, "acct_demo", `subject=${order}`);
    for (const d of deliveries) {
      const detail = await api.get(`/api/accounts/acct_demo/deliveries/${d.id}`);
      expect(detail.timeline.map((t: any) => t.result?.statusCode)).toEqual([200]);
    }

    const received = (await requests(api, "shop")).filter((r) => r.type?.startsWith("order."));
    expect(received).toHaveLength(3);
    expect(received.every((r) => r.verdict === "applied")).toBeTruthy();
    expect(new Set(received.map((r) => r.webhookId))).toEqual(new Set(deliveries.map((d) => d.eventId)));
    const mirror = await api.get(`/api/demo-merchant/accounts/acct_demo/orders/${order}`);
    expect([mirror.status, mirror.version]).toEqual(["SHIPPED", 3]);
    const revenue = await api.get("/api/demo-merchant/accounts/acct_demo/revenue");
    expect(revenue.entries.filter((e: any) => e.orderId === order).map((e: any) => e.amountCents)).toEqual([4200]);
  });

  await test.step("3. acct_other sees nothing", async () => {
    await open(page, "deliveries", "acct_other");
    const other = (await api.get<any[]>("/api/accounts/acct_other/endpoints")).find((e) => e.status === "ACTIVE");
    expect(await deliveriesOf(api, "acct_other", `endpointId=${other.id}`)).toHaveLength(0);
    expect((await requests(api, "other")).filter((r) => r.type?.startsWith("order."))).toHaveLength(0);
  });

  await test.step("4. One trace: gateway -> orders-service (outbox relay) -> delivery-service (webhook attempt)", async () => {
    await open(page, "store", "acct_demo");
    await page.getByTestId("behind-the-scenes-toggle").click();
    await expect(page.getByTestId("request-log")).toBeVisible();
    const jaeger = process.env.JAEGER_URL ?? "http://localhost:31130";
    const spans = await eventually(async () => {
      const r = await page.request.get(`${jaeger}/api/v3/traces/${createTrace}`);
      if (!r.ok()) return undefined;
      const body = await r.json();
      const names: string[] = [];
      for (const rs of body.result.resourceSpans) {
        const service = rs.resource.attributes.find((a: any) => a.key === "service.name").value.stringValue;
        for (const ss of rs.scopeSpans) for (const s of ss.spans) names.push(`${service}|${s.name}`);
      }
      // Services export spans in batches: wait until every part of the path has arrived.
      const complete = names.some((n) => n.startsWith("gateway|")) && names.includes("orders-service|outbox relay")
        && names.includes("delivery-service|webhook attempt");
      return complete ? names : undefined;
    }, 30_000, "the trace spans gateway, outbox relay and webhook attempt");
    expect(spans.some((n) => n.startsWith("gateway|"))).toBeTruthy();
    expect(spans).toContain("orders-service|outbox relay");
    await page.goto(`${jaeger}/trace/${createTrace}`);
    await expect(page.getByText("delivery-service").first()).toBeVisible({ timeout: 15_000 });
  });
});
