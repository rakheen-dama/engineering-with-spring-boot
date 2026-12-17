import { expect, test } from "@playwright/test";
import { actionIds, ensureNothingRunning, saveActions, sh } from "../support/machine";

saveActions();

test("D4 state stays right when the app is driven outside the dashboard", async ({ page, request }) => {
  ensureNothingRunning();
  await page.goto("/");
  await expect(page.getByTestId("nothing-running")).toBeVisible();
  const before = await actionIds(request);

  // 1. a terminal starts it (run.sh waits until it is healthy)
  sh("showcase/webhooks/run.sh", ["up", "--no-build"]);
  const healthy = Date.now();
  await expect(page.getByTestId("running-summary")).toHaveText("webhooks · local · Healthy", { timeout: 10_000 });
  expect(Date.now() - healthy).toBeLessThan(10_000);
  expect(await actionIds(request)).toEqual(before);

  // 2. a terminal stops it
  sh("showcase/webhooks/run.sh", ["down"]);
  const stopped = Date.now();
  await expect(page.getByTestId("nothing-running")).toBeVisible({ timeout: 10_000 });
  expect(Date.now() - stopped).toBeLessThan(10_000);
  expect(await actionIds(request)).toEqual(before);
});
