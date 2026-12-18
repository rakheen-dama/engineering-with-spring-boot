import { expect, test } from "@playwright/test";
import { k3dReleases, saveActions, sh } from "../support/machine";

saveActions();

test("D3 stop", async ({ page }) => {
  // setup: webhooks on k3d (D2 leaves it there)
  if (!k3dReleases().some((r) => r.startsWith("showcase-webhooks/"))) {
    sh("showcase/webhooks/deploy/k3d.sh", ["up", "--replace", "--no-build"], 15 * 60_000);
  }
  await page.goto("/");
  await expect(page.getByTestId("running-summary")).toHaveText(/webhooks · k3d/, { timeout: 30_000 });

  await page.getByTestId("running-stop").click();
  await page.getByTestId("confirm-ok").click();
  await expect(page.getByTestId("action-command")).toHaveText("showcase/webhooks/deploy/k3d.sh down");
  const clicked = Date.now();
  await expect(page.getByTestId("action-drawer")).toHaveAttribute("data-state", "succeeded", { timeout: 3 * 60_000 });
  expect(Date.now() - clicked).toBeLessThan(3 * 60_000);
  await expect(page.getByTestId("action-exit")).toHaveText("exit 0");
  await page.getByTestId("action-close").click();

  await expect(page.getByTestId("nothing-running")).toBeVisible({ timeout: 10_000 });
  expect(k3dReleases()).toEqual([]);
  await expect(page.getByTestId("cluster-status")).toHaveText("Running");
});
