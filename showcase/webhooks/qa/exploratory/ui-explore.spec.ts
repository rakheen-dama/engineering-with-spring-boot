import { expect, test, type Page } from "@playwright/test";

// Exploratory UI pass (QA run 2026-12-17, local): refresh and back, two tabs, account switching, double submits,
// edge input in forms, console errors. Each test is a reproduction: it fails when the problem is present.

function watchConsole(page: Page) {
  const errors: string[] = [];
  page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
  page.on("pageerror", (e) => errors.push(`pageerror: ${e.message}`));
  return errors;
}

const screens = ["endpoints", "deliveries", "dead-letters", "store", "demo-merchant"];

test("every screen survives a reload and back/forward, with no console errors", async ({ page }) => {
  const errors = watchConsole(page);
  for (const s of screens) {
    await page.goto(`/#/${s}`);
    await expect(page.getByTestId(`nav-${s}`)).toBeVisible();
  }
  await page.reload();
  await expect(page.getByTestId("nav-demo-merchant")).toBeVisible();
  for (let i = 0; i < 3; i++) await page.goBack();
  expect(page.url()).toContain("#/deliveries");
  await page.goForward();
  expect(page.url()).toContain("#/dead-letters");
  expect(errors, errors.join("\n")).toEqual([]);
});

test("an unknown route shows something sensible", async ({ page }) => {
  const errors = watchConsole(page);
  await page.goto("/#/nope");
  await expect(page.getByTestId("account-switcher")).toBeVisible();
  expect(errors, errors.join("\n")).toEqual([]);
});

test("the selected account survives a reload", async ({ page }) => {
  await page.goto("/#/store");
  await page.getByTestId("account-switcher").selectOption("acct_other");
  await page.reload();
  await expect(page.getByTestId("account-switcher")).toHaveValue("acct_other");
});

test("switching account clears the other account's orders from the Store", async ({ page, request }) => {
  const mine = (await (await request.post("/api/accounts/acct_demo/orders", { data: { amountCents: 4242 } })).json()).id;
  await page.goto("/#/store");
  await page.getByTestId("account-switcher").selectOption("acct_demo");
  await expect(page.locator(`[data-testid="order-row"][data-order-id="${mine}"]`)).toBeVisible();
  await page.getByTestId("account-switcher").selectOption("acct_other");
  await page.waitForTimeout(1500);
  const ids = await page.getByTestId("order-row").evaluateAll((rows) => rows.map((r) => r.getAttribute("data-order-id")));
  expect(ids).not.toContain(mine);
});

test("double-clicking Create order makes one order per click at most, and the button doesn't stay stuck", async ({ page, request }) => {
  await page.goto("/#/store");
  await page.getByTestId("account-switcher").selectOption("acct_other");
  const before = (await (await request.get("/api/accounts/acct_other/orders")).json()).length;
  await page.getByTestId("order-amount").fill("1234");
  await page.getByTestId("create-order").dblclick();
  await page.waitForTimeout(2000);
  const after = (await (await request.get("/api/accounts/acct_other/orders")).json()).length;
  test.info().annotations.push({ type: "note", description: `double click created ${after - before} orders` });
  expect(after - before).toBeGreaterThanOrEqual(1);
  expect(after - before).toBeLessThanOrEqual(2);
  await expect(page.getByTestId("create-order")).toBeEnabled();
});

test("Add endpoint with an invalid URL shows the reason inline, and the form keeps its input", async ({ page }) => {
  const errors = watchConsole(page);
  await page.goto("/#/endpoints");
  await page.getByTestId("account-switcher").selectOption("acct_other");
  await page.getByTestId("endpoint-url-input").fill("not a url");
  await page.getByTestId("add-endpoint").click();
  await expect(page.getByText(/url|http/i).first()).toBeVisible();
  await expect(page.getByTestId("endpoint-url-input")).toHaveValue("not a url");
  expect(errors.filter((e) => !/status of 4\d\d/.test(e)), errors.join("\n")).toEqual([]);
});

test("two tabs: an endpoint disabled in one tab shows Disabled in the other after a refresh", async ({ browser, request }) => {
  const body = await (await request.post("/api/accounts/acct_other/endpoints", { data: { url: "https://example.com/two-tabs", eventTypes: ["order.created"] } })).json();
  const id = body.endpoint?.id ?? body.id;
  const ctx = await browser.newContext();
  const [a, b] = [await ctx.newPage(), await ctx.newPage()];
  for (const p of [a, b]) { await p.goto("/#/endpoints"); await p.getByTestId("account-switcher").selectOption("acct_other"); }
  const rowIn = (p: Page) => p.locator(`[data-testid="endpoint-row"][data-endpoint-id="${id}"]`);
  await expect(rowIn(a)).toBeVisible();
  await rowIn(a).click();
  await a.getByTestId("disable-endpoint").click();
  await a.getByTestId("disable-confirm").click();
  await expect(rowIn(a)).toContainText(/disabled/i);
  await b.reload();
  await b.getByTestId("account-switcher").selectOption("acct_other");
  await expect(rowIn(b)).toContainText(/disabled/i);
  await ctx.close();
});

test("the Behind the scenes panel lists calls with trace links", async ({ page }) => {
  await page.goto("/#/deliveries");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log-row").first()).toBeVisible();
  const href = await page.getByTestId("trace-link").first().getAttribute("href");
  // The environment's Jaeger (local: localhost:31130; k3d: jaeger.localhost:38080), as /api/meta reports it.
  const jaeger = (process.env.JAEGER_URL ?? "http://localhost:31130").replace(/[.]/g, "\\.");
  expect(href).toMatch(new RegExp(`^${jaeger}/trace/[0-9a-f]{32}$`));
});
