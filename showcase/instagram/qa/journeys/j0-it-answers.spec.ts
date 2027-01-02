import { expect, test } from "@playwright/test";
import { health } from "../support/api.ts";

// Not of ACCEPTANCE.md: the page and the API are there.

test("J0 it answers", async ({ page }) => {
  await page.goto("/");
  await expect(page).toHaveTitle(/Halfstop/);
  expect((await health()).status).toBe("UP");
});
