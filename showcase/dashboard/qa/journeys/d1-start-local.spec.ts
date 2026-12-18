import { expect, test } from "@playwright/test";
import { composeRunning, ensureNothingRunning, saveActions } from "../support/machine";

saveActions();

test("D1 start an app locally from the dashboard", async ({ page, request }) => {
  ensureNothingRunning();
  await page.goto("/");
  await expect(page.getByTestId("nothing-running")).toBeVisible();
  const rebuild = page.getByTestId("rebuild-webhooks");
  if ((await rebuild.getAttribute("data-state")) === "checked") await rebuild.click();
  await expect(rebuild).toHaveAttribute("data-state", "unchecked");

  // 1. Start (Local), rebuild off
  const clicked = Date.now();
  await page.getByTestId("start-local-webhooks").click();
  const drawer = page.getByTestId("action-drawer");
  await expect(page.getByTestId("action-command")).toHaveText("showcase/webhooks/run.sh up --no-build");
  // output as it arrives: lines are there while the action is still running
  await expect(page.getByTestId("action-output")).toContainText("Starting showcase-webhooks", { timeout: 60_000 });
  await expect(drawer).toHaveAttribute("data-state", "running");
  await expect(drawer).toHaveAttribute("data-state", "succeeded", { timeout: 4 * 60_000 });
  expect(Date.now() - clicked).toBeLessThan(4 * 60_000);
  await expect(page.getByTestId("action-exit")).toHaveText("exit 0");
  await page.getByTestId("action-close").click();

  await expect(page.getByTestId("running-summary")).toHaveText("webhooks · local · Healthy", { timeout: 30_000 });
  await expect(page.getByTestId("part-row")).toHaveCount(8);
  await expect
    .poll(async () => (await page.getByTestId("part-memory").allTextContents()).filter((t) => t.startsWith("–")).length, { timeout: 30_000 })
    .toBe(0);

  expect(composeRunning()).toContain("showcase-webhooks");
  expect((await request.get("http://localhost:31100/")).status()).toBe(200);

  await page.getByTestId("behind-the-scenes-toggle").click();
  // the command log is newest first and outlives one run of the journeys: this action's row is the newest match
  const row = page.getByTestId("command-row").filter({ hasText: "showcase/webhooks/run.sh up --no-build" }).first();
  await expect(row).toContainText("exit 0");
  await expect(row).toContainText(/\d+ ms/);
  await page.screenshot({ path: test.info().outputPath("d1-running.png"), fullPage: true });
});
