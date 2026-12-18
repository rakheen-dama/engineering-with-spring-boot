import { expect, test } from "@playwright/test";
import { actionIds, composeRunning, getJson, k3dReleases, post, saveActions, sh } from "../support/machine";

saveActions();

test("D2 move it to k3d: confirmation, local stopped first, never both", async ({ page, request }) => {
  // setup: webhooks running locally, nothing on k3d
  if (k3dReleases().length > 0) sh("showcase/webhooks/deploy/k3d.sh", ["down"]);
  if (!composeRunning().includes("showcase-webhooks")) sh("showcase/webhooks/run.sh", ["up", "--no-build"]);

  // 1. the API refuses a start that would make two
  const before = await actionIds(request);
  const refused = await post(request, "/api/apps/webhooks/start", { env: "k3d", replace: false });
  expect(refused.status()).toBe(409);
  expect((await refused.json()).running).toEqual(["webhooks (local)"]);
  expect(await actionIds(request)).toEqual(before);

  // 2. the page asks first; Cancel creates nothing
  await page.goto("/");
  await expect(page.getByTestId("running-summary")).toHaveText(/webhooks · local/);
  await page.getByTestId("start-k3d-webhooks").click();
  await expect(page.getByTestId("confirm-dialog")).toBeVisible();
  await expect(page.getByTestId("confirm-running")).toHaveText("webhooks (local)");
  await expect(page.getByTestId("confirm-body")).toContainText("stopped first");
  await page.getByTestId("confirm-cancel").click();
  await expect(page.getByTestId("confirm-dialog")).toBeHidden();
  expect(await actionIds(request)).toEqual(before);
  expect(composeRunning()).toContain("showcase-webhooks");

  // 3. confirm: local is stopped first, then k3d; never both
  const samples: { running: number; violation: boolean }[] = [];
  let sampling = true;
  const sampler = (async () => {
    while (sampling) {
      const s = await getJson(request, "/api/state");
      samples.push({ running: s.running.length, violation: s.violation });
      await new Promise((r) => setTimeout(r, 2000));
    }
  })();
  const clicked = Date.now();
  await page.getByTestId("start-k3d-webhooks").click();
  await page.getByTestId("confirm-ok").click();
  await expect(page.getByTestId("action-command")).toHaveText("showcase/webhooks/deploy/k3d.sh up --replace --no-build");
  await expect(page.getByTestId("action-drawer")).toHaveAttribute("data-state", "succeeded", { timeout: 10 * 60_000 });
  expect(Date.now() - clicked).toBeLessThan(10 * 60_000);
  await expect(page.getByTestId("action-exit")).toHaveText("exit 0");
  sampling = false;
  await sampler;
  await page.getByTestId("action-close").click();

  await expect(page.getByTestId("running-summary")).toHaveText("webhooks · k3d · Healthy", { timeout: 60_000 });
  expect(await page.getByTestId("part-row").count()).toBeGreaterThan(0);
  expect(composeRunning()).toEqual([]);
  expect(samples.length).toBeGreaterThan(5);
  expect(Math.max(...samples.map((s) => s.running))).toBeLessThanOrEqual(1);
  expect(samples.some((s) => s.violation)).toBe(false);
  await page.screenshot({ path: test.info().outputPath("d2-k3d.png"), fullPage: true });
});
