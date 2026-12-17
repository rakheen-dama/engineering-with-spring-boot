import { expect, test } from "@playwright/test";

// Finding (QA 2026-12-17, local): an amount in cents with a fraction is accepted and silently truncated.
// POST /api/accounts/{a}/orders {"amountCents": 1.5} answers 201 with amountCents 1
// (Jackson coerces a float to a long). Money must not change silently: expected a 400 ProblemDetail, and the form
// should not allow it. This test fails while the problem is present.

test("API: a fractional amountCents is refused, not truncated", async ({ request }) => {
  const r = await request.post("/api/accounts/acct_other/orders", { data: { amountCents: 1.5 } });
  const body = await r.text();
  test.info().annotations.push({ type: "api", description: `POST orders {amountCents: 1.5} -> ${r.status()} trace ${r.headers()["x-trace-id"]} ${body}` });
  expect(r.status(), body).toBe(400);
});

// The Store's amount field strips every non-digit as you type (Store.tsx: replace(/[^0-9]/g, "")), so "1.5" becomes
// "15" and "-5" becomes "5": the order is created for an amount the user didn't type. Expected: the input is refused
// with a reason (or kept as typed and Create disabled), never rewritten into another number.
for (const [typed, rewritten] of [["1.5", "15"], ["-5", "5"]]) {
  test(`UI: typing "${typed}" is not silently rewritten into "${rewritten}"`, async ({ page }) => {
    await page.goto("/#/store");
    await page.getByTestId("account-switcher").selectOption("acct_other");
    await page.getByTestId("order-amount").fill("");
    await page.getByTestId("order-amount").pressSequentially(typed);
    const value = await page.getByTestId("order-amount").inputValue();
    const enabled = await page.getByTestId("create-order").isEnabled();
    test.info().annotations.push({ type: "note", description: `typed ${typed}: field shows "${value}", Create enabled: ${enabled}` });
    expect(value === rewritten && enabled, `field shows "${value}" and Create is ${enabled ? "enabled" : "disabled"}`).toBe(false);
  });
}
