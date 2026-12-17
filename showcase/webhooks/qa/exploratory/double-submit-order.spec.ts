import { expect, test } from "@playwright/test";

// Finding (QA 2026-12-17, local): double-clicking "Create order" on the Store creates two orders. The button stays
// enabled while the first request is in flight, and POST /orders has no idempotency key, so each click is a new
// order (and a new set of webhooks). Expected: one click in flight at a time. Fails while the problem is present.
test("double-clicking Create order creates one order", async ({ page, request }) => {
  await page.goto("/#/store");
  await page.getByTestId("account-switcher").selectOption("acct_other");
  const before = (await (await request.get("/api/accounts/acct_other/orders")).json()).length;
  await page.getByTestId("order-amount").fill("1234");
  await page.getByTestId("create-order").dblclick();
  await page.waitForTimeout(2000);
  const after = (await (await request.get("/api/accounts/acct_other/orders")).json()).length;
  expect(after - before).toBe(1);
});
