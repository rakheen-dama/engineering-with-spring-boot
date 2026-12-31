import { expect, test } from "@playwright/test";
import { send } from "../support/api";

// Not of ACCEPTANCE.md: the page and the API are there, and the switcher's seven people.

test("J0 it answers", async ({ page }) => {
  await page.goto("/");
  await expect(page).toHaveTitle(/Kerbline/);
  const { items } = (await send({ method: "GET", path: "/api/city/people" })).body;
  expect(items.map((p: { id: string }) => p.id)).toEqual(["ada", "ben", "cas", "dee", "eli", "finn", "gwen"]);
});
