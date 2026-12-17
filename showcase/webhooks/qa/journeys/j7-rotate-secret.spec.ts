import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { connectDemoMerchant, createOrder, deliveriesOf, freshStart, health, open, openHook, requests } from "../support/hookline";

// ACCEPTANCE.md J7. Rotating a secret without breaking the merchant.

test("J7 rotate a secret", async ({ page, request }) => {
  const api = new Api(request);
  await freshStart(api);
  const endpoint = await connectDemoMerchant(page, api, "acct_demo", "shop");
  let newSecret = "";

  await test.step("1. Rotate: new secret once; the previous signs for 24 h", async () => {
    await open(page, "endpoints", "acct_demo");
    await page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${endpoint}"]`).click();
    const rotatedAt = Date.now();
    await page.getByTestId("rotate-secret").click();
    await page.getByTestId("rotate-confirm").click();
    newSecret = (await page.getByTestId("secret-value").textContent())!;
    expect(newSecret).toMatch(/^whsec_/);
    await expect(page.getByTestId("rotation-overlap")).toContainText("previous secret signs until");
    const until = new Date((await api.get<any[]>("/api/accounts/acct_demo/endpoints")).find((e) => e.id === endpoint).previousSecretExpiresAt).getTime();
    expect(Math.abs(until - (rotatedAt + 24 * 3600_000))).toBeLessThan(60_000);
    await eventually(async () => (await health(api, "acct_demo", endpoint))?.replicaVersion === 2, 5_000, "the copy has the rotation");
  });

  await test.step("2. The merchant hasn't switched: still applied, signed twice", async () => {
    const order = await createOrder(api, "acct_demo", 7100);
    await eventually(async () => (await deliveriesOf(api, "acct_demo", `subject=${order}&status=DELIVERED`)).length === 1, 10_000, "delivered");
    const r = (await requests(api, "shop")).find((x) => x.type === "order.created");
    expect(r.verdict).toBe("applied");
    expect(r.headers["webhook-signature"].split(" ").filter((s: string) => s.startsWith("v1,"))).toHaveLength(2);
  });

  await test.step("3. The merchant switches to the new secret only", async () => {
    await openHook(page, "shop");
    await page.getByTestId("secret-input").fill(newSecret);
    await page.getByTestId("use-only-secret").click();
    await expect(page.getByTestId("merchant-secret")).toHaveCount(1);
    const order = await createOrder(api, "acct_demo", 7200);
    await eventually(async () => (await deliveriesOf(api, "acct_demo", `subject=${order}&status=DELIVERED`)).length === 1, 10_000, "delivered");
    const last = (await requests(api, "shop")).filter((x) => x.type === "order.created")[0];
    expect(last.verdict).toBe("applied");
  });
});
