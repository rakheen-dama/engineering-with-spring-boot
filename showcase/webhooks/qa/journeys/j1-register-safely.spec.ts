import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { connectDemoMerchant, createOrder, deliveriesOf, health, open, requests, setRefuseChallenge } from "../support/hookline";

// ACCEPTANCE.md J1. Register an endpoint, safely. Needs a fresh system (./run.sh reset && ./run.sh up --no-build):
// step 2 counts acct_demo's endpoints.

test("J1 register an endpoint, safely", async ({ page, request, baseURL }) => {
  const api = new Api(request);
  expect(await api.get<any[]>("/api/accounts/acct_demo/endpoints"), "J1 needs a fresh system: run ./run.sh reset first").toHaveLength(0);

  await test.step("1. Connect demo merchant, all three types", async () => {
    const id = await connectDemoMerchant(page, api, "acct_demo", "shop");
    const row = page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${id}"]`);
    await expect(row.getByTestId("endpoint-status")).toHaveText("Active");
    await expect(page.getByTestId("secret-value")).toHaveText(/^whsec_/);
    await page.reload();
    await expect(page.getByTestId("secret-once")).toHaveCount(0);
    const challenges = (await requests(api, "shop")).filter((r) => r.verdict === "challenge echoed");
    expect(challenges).toHaveLength(1);
  });

  await test.step("2. An internal address is refused", async () => {
    await open(page, "endpoints", "acct_demo");
    await page.getByTestId("endpoint-url-input").fill("http://169.254.169.254/latest/meta-data");
    await page.getByTestId("add-endpoint").click();
    await expect(page.getByTestId("endpoint-form-error")).toContainText("422");
    await expect(page.getByTestId("endpoint-form-error")).toContainText("internal address");
    await expect(page.getByTestId("endpoint-row")).toHaveCount(1);
    expect(await api.get<any[]>("/api/accounts/acct_demo/endpoints")).toHaveLength(1);
  });

  let otherId = "";
  await test.step("3. A URL that refuses the challenge stays pending", async () => {
    await setRefuseChallenge(page, "other", true);
    const base = (await api.get("/api/demo-merchant/info")).hookBaseUrl;
    await open(page, "endpoints", "acct_demo");
    for (const t of ["order.paid", "order.shipped"]) await page.getByTestId(`event-type-${t}`).click();
    await page.getByTestId("endpoint-url-input").fill(`${base}/other`);
    await page.getByTestId("add-endpoint").click();
    const row = page.locator('[data-testid="endpoint-row"][data-selected="true"]');
    await expect(row.getByTestId("endpoint-status")).toHaveText("Pending verification");
    otherId = (await row.getAttribute("data-endpoint-id"))!;
  });

  await test.step("4. A pending endpoint gets nothing", async () => {
    await createOrder(api, "acct_demo", 100);
    await page.waitForTimeout(5_000);
    expect((await requests(api, "other")).filter((r) => r.type === "order.created")).toHaveLength(0);
    expect(await deliveriesOf(api, "acct_demo", `endpointId=${otherId}`)).toHaveLength(0);
  });

  await test.step("5. Verify once the challenge is echoed", async () => {
    await setRefuseChallenge(page, "other", false);
    await open(page, "endpoints", "acct_demo");
    await page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${otherId}"]`).click();
    await page.getByTestId("verify-endpoint").click();
    const row = page.locator(`[data-testid="endpoint-row"][data-endpoint-id="${otherId}"]`);
    await expect(row.getByTestId("endpoint-status")).toHaveText("Active");
    const source = (await api.get<any[]>("/api/accounts/acct_demo/endpoints")).find((e) => e.id === otherId).version;
    await eventually(async () => (await health(api, "acct_demo", otherId))?.replicaVersion === source, 2_000, "replica version equals the source's");
    await expect(page.getByTestId("replica-version")).toHaveAttribute("data-lag", "0");
  });
  void baseURL;
});
