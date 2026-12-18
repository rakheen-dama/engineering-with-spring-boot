import { expect, test } from "@playwright/test";
import { Api } from "../support/api";

// One spec per journey in the app's ACCEPTANCE.md (j1-<slug>.spec.ts, ...). Replace this example.

test("J0 the app answers", async ({ page, request }) => {
  const api = new Api(request);
  await page.goto("/");
  await expect(page).toHaveTitle(/.+/);
  expect(await api.get("/api/meta")).toBeTruthy();
});
