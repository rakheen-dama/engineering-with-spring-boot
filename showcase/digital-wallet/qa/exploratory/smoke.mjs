// node exploratory/smoke.mjs: the built UI as the gateway serves it. Money in, across and out on the page, the bell and
// Books; nothing may be refused by the page policy, fail to load, or throw.
import { chromium } from "@playwright/test";
import { BASE_URL } from "../support/env.ts";

const said = [];
const browser = await chromium.launch();
const page = await (await browser.newContext({ baseURL: BASE_URL, viewport: { width: 1440, height: 900 } })).newPage();
page.on("console", (m) => ["error", "warning"].includes(m.type()) && said.push(`console ${m.type()}: ${m.text()}`));
page.on("pageerror", (e) => said.push(`page error: ${e}`));
page.on("requestfailed", (r) => said.push(`failed: ${r.method()} ${r.url()} ${r.failure()?.errorText}`));
page.on("response", (r) => r.status() >= 400 && said.push(`${r.status()}: ${r.request().method()} ${r.url()}`));
const id = (name) => page.getByTestId(name);
const run = Date.now().toString(36);
const open = async (handle, name) => {
  if (await id("acting-as").isVisible()) await id("acting-as").click();
  await id("open-account").click();
  await id("open-handle").fill(handle);
  await id("open-name").fill(name);
  await id("open-submit").click();
  await page.locator(`[data-testid="acting-as"][data-handle="${handle}"]`).waitFor();
};
const link = async (what) => { await id("link-open").click(); await id(`link-${what}`).check(); await id("link-submit").click(); await id("link-form").waitFor({ state: "detached" }); };
const has = (amount) => page.locator(`[data-testid="balance"][data-amount="${amount}"]`).waitFor({ timeout: 10_000 });
const outcome = (status) => page.locator(`[data-testid="outcome"][data-status="${status}"], [data-status="${status}"]`).first().waitFor({ timeout: 15_000 });

await page.goto("/");
await id("chooser").waitFor();
await open(`ben-${run}`, "Ben");
await open(`ada-${run}`, "Ada");
await link("test-card"); await link("test-bank");
await id("top-up-open").click(); await id("top-up-amount").fill("100.00"); await id("top-up-submit").click(); await outcome("credited");
await page.keyboard.press("Escape"); await has(10_000);
await id("send-open").click(); await id("send-to").fill(`ben-${run}`); await id("send-amount").fill("30.00"); await id("send-submit").click(); await id("send-said").waitFor();
await page.keyboard.press("Escape"); await has(7000);
await id("cash-out-open").click(); await id("cash-out-amount").fill("20.00"); await id("cash-out-submit").click(); await outcome("paid");
await page.keyboard.press("Escape"); await has(5000);
await id("bell").click(); await page.getByText("has been paid to your bank").first().waitFor(); await page.keyboard.press("Escape");
await id("nav-money").click(); await id("nav-outside").click(); await id("outside-banner").waitFor();
await id("acting-as").click(); await id("switch-operator").click();
await id("nav-books").click(); await id("check-now").click();
for (const question of ["question-ledger", "question-network"]) await page.locator(`[data-testid="${question}"][data-started-at]:not([data-started-at=""])`).waitFor();
await page.screenshot({ path: process.argv[2] ?? "test-results/smoke-books.png", fullPage: true });
await page.goto("/swagger-ui.html"); await page.waitForLoadState("networkidle");
console.log(said.length ? said.join("\n") : "nothing refused, failed or thrown");
await browser.close();
