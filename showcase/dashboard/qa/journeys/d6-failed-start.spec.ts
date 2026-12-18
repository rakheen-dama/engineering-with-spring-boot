import { expect, test } from "@playwright/test";
import { composeRunning, ensureNothingRunning, getJson, holdPort, saveActions } from "../support/machine";

saveActions();

test("D6 a failing start leaves nothing half-running", async ({ page, request }) => {
  ensureNothingRunning();
  // 1. another program holds the Postgres slot
  const holder = holdPort(31120);
  try {
    await new Promise((r) => setTimeout(r, 1000));
    await page.goto("/");
    const rebuild = page.getByTestId("rebuild-webhooks");
    if ((await rebuild.getAttribute("data-state")) === "checked") await rebuild.click();

    // 2. Start fails, and the same action cleans up
    await page.getByTestId("start-local-webhooks").click();
    const drawer = page.getByTestId("action-drawer");
    await expect(drawer).toHaveAttribute("data-state", "failed", { timeout: 5 * 60_000 });
    await expect(page.getByTestId("action-exit")).not.toHaveText("exit 0");
    await expect(page.getByTestId("action-output")).toContainText(/31120.*(already allocated|address already in use|not available)|port is already allocated/i);
    await expect(page.getByTestId("action-cleanup")).toContainText("showcase/webhooks/run.sh down");
    await expect(page.getByTestId("action-output")).toContainText("$ showcase/webhooks/run.sh down");
    const id = await page.getByTestId("action-drawer").getAttribute("data-action-id");
    const actions = await getJson<any[]>(request, "/api/actions");
    const failed = id ? actions.find((a) => a.id === id) : actions[0];
    expect(failed.cleanup.exitCode).toBe(0);
    await page.screenshot({ path: test.info().outputPath("d6-failed.png"), fullPage: true });
    await page.getByTestId("action-close").click();

    expect(composeRunning(true)).not.toContain("showcase-webhooks");
    await expect(page.getByTestId("nothing-running")).toBeVisible({ timeout: 10_000 });
  } finally {
    holder.kill();
  }

  // 3. the port is free again: the same Start works
  await new Promise((r) => setTimeout(r, 1000));
  await page.getByTestId("start-local-webhooks").click();
  await expect(page.getByTestId("action-drawer")).toHaveAttribute("data-state", "succeeded", { timeout: 4 * 60_000 });
  await page.getByTestId("action-close").click();
  await expect(page.getByTestId("running-summary")).toHaveText("webhooks · local · Healthy", { timeout: 30_000 });
  await page.getByTestId("running-stop").click();
  await page.getByTestId("confirm-ok").click();
  await expect(page.getByTestId("action-drawer")).toHaveAttribute("data-state", "succeeded", { timeout: 3 * 60_000 });
  await page.getByTestId("action-close").click();
  await expect(page.getByTestId("nothing-running")).toBeVisible({ timeout: 10_000 });
});
