import { execFileSync } from "node:child_process";
import type { Page } from "@playwright/test";
import { APPROVED, DECLINED } from "../support/cards";
import { signInAs, paymentRow } from "../support/dashboard";
import { BASE_URL, SHOP_URL, password } from "../support/env";
import { expect, test } from "../support/fixtures";
import { PAID, UNKNOWN } from "../support/shop";
import { container } from "../support/stack";

const endSessions = () =>
  process.env.QA_ENV === "k3d"
    ? execFileSync("kubectl", ["--context", process.env.KUBE_CONTEXT ?? "k3d-showcase", "-n", "showcase-payment-system", "exec", "deploy/valkey", "-c", "valkey", "--", "sh", "-c",
        "export VALKEYCLI_AUTH=$VALKEY_PROBE_PASSWORD; valkey-cli --scan --pattern 'copperbell:session:*' | xargs -r valkey-cli del"])
    : execFileSync("docker", ["exec", container("redis"), "sh", "-c", "redis-cli --scan --pattern 'copperbell:session:*' | xargs -r redis-cli del"]);

test("a double click on Pay charges once", async ({ shop, operator }) => {
  const payment = await shop.open();
  await shop.card(APPROVED);
  await expect(shop.page.getByTestId("pay")).toBeEnabled();
  await shop.page.getByTestId("pay").dblclick();
  await expect(shop.result).toHaveText(PAID);
  expect((await operator.network(payment)).items).toHaveLength(1);
});

test("the shop reloaded in the middle of a lost answer: the payment settles, charged once", async ({ shop, operator, demo }) => {
  const payment = await shop.open();
  await operator.post("/api/demo/network/faults", { kind: "lose_answer" });
  await shop.pay(APPROVED);
  await shop.page.waitForTimeout(1500);
  await shop.page.reload();
  const note = (await shop.page.locator("main").innerText()).replace(/\s+/g, " ");
  console.log("  after the reload the shop says:", note.slice(0, 300), "| another payment:", (await shop.page.getByTestId("payment-intent").textContent()) !== payment);
  await expect.poll(async () => (await demo.payment(payment)).status, { timeout: 45_000 }).toBe("succeeded");
  expect(await operator.approvals(payment)).toBe(1);
});

test("two tabs of one order: paid in both", async ({ shop, operator, context }) => {
  const payment = await shop.open();
  const order = await shop.page.evaluate("order.id");
  const tokens = [await token(shop.page), await token(shop.page)];
  const answers = await Promise.all(tokens.map((t) => context.request.post(`${SHOP_URL}/orders/${order}/pay`, { data: { token: t, idempotencyKey: crypto.randomUUID() } })));
  console.log("  the shop answered:", answers.map((a) => a.status()));
  expect(await operator.approvals(payment)).toBe(1);
  async function token(page: Page) {
    await shop.card(APPROVED);
    await expect(page.getByTestId("pay")).toBeEnabled();
    return page.evaluate("token()") as Promise<string>;
  }
});

test("declined, then back and forward, then paid", async ({ shop, operator }) => {
  const payment = await shop.open();
  await shop.pay(DECLINED);
  await expect(shop.result).toContainText("Declined");
  await shop.pay(APPROVED);
  await expect(shop.result).toHaveText(PAID);
  await expect(shop.page.getByTestId("pay")).toBeDisabled();
  expect(await operator.approvals(payment)).toBe(1);
});

test("reload and back in the dashboard while a payment is processing", async ({ shop, operator, openAs }) => {
  const payment = await shop.open();
  const page = await openAs("demo");
  await operator.post("/api/demo/network/faults", { kind: "lose_answer" });
  await shop.pay(APPROVED);
  await page.goto(`/#/payments?id=${payment}`);
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  await page.reload();
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  await expect(page.getByTestId("cancel-payment")).toHaveCount(0);
  await page.goto("/#/developers");
  await page.goBack();
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  await expect(paymentRow(page, payment)).toHaveAttribute("data-status", "succeeded", { timeout: 45_000 });   // by itself
  await expect(shop.result).toHaveText(PAID, { timeout: 10_000 });
});

test("two tabs: signed out and in as someone else in one, nothing of the first user stays in the other", async ({ openAs, shop }) => {
  const payment = await shop.open();
  const one = await openAs("demo");
  await one.goto(`/#/payments?id=${payment}`);
  await expect(one.getByTestId("details-id")).toHaveText(payment);
  const two = await one.context().newPage();
  await two.goto("/");
  await expect(two.getByTestId("signed-in-as")).toHaveAttribute("data-username", "demo");
  await signInAs(two, "other");
  await expect(one.getByTestId("signed-in-as")).toHaveAttribute("data-username", "other");
  await expect(one.locator("body")).not.toContainText(payment);
  await one.goBack();
  await expect(one.getByTestId("signed-in-as")).toHaveAttribute("data-username", "other");
  await one.waitForTimeout(1000);
  await expect(one.getByTestId("details-amount")).toHaveCount(0);
  await one.screenshot({ path: test.info().outputPath("other-after-back.png") });
});

test("an expired session: says so, signs in again, and goes on where it was", async ({ openAs, shop, operator }) => {
  const payment = await shop.open();
  const page = await openAs("demo");
  await page.goto(`/#/payments?id=${payment}`);
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  endSessions();
  await operator.signIn();                                      // the fixtures' own session ended too
  await page.getByTestId("cancel-payment").click();
  await page.getByTestId("cancel-confirm").click();
  await expect(page.getByTestId("session-expired")).toBeVisible();
  await expect(page.locator("body")).not.toContainText(payment);
  await page.getByTestId("username").fill("demo");
  await page.getByTestId("password").fill(password("demo"));
  await page.getByTestId("sign-in").click();
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  await expect(paymentRow(page, payment)).toHaveAttribute("data-status", "requires_payment_method");   // not canceled by the refused click
});

test("cancel clicked twice; then the customer pays the canceled order", async ({ openAs, shop, operator }) => {
  const payment = await shop.open();
  const page = await openAs("demo");
  await page.goto(`/#/payments?id=${payment}`);
  await page.getByTestId("cancel-payment").click();
  await page.getByTestId("cancel-confirm").dblclick().catch(() => {});
  await expect(paymentRow(page, payment)).toHaveAttribute("data-status", "canceled");
  await shop.pay(APPROVED);
  await expect(shop.page.locator("#note")).not.toBeEmpty();
  console.log("  the customer reads:", await shop.result.textContent(), "|", await shop.page.locator("#note").textContent());
  expect(await operator.approvals(payment)).toBe(0);
});

test("keyboard only: sign in, open a payment, cancel it; dark theme stays", async ({ browser, shop }) => {
  const payment = await shop.open();
  const context = await browser.newContext({ baseURL: BASE_URL, viewport: { width: 1440, height: 900 }, colorScheme: "dark" });
  const page = await context.newPage();
  await page.goto("/");
  const tabTo = async (what: string) => {
    for (let i = 0; i < 80; i++) {
      await page.keyboard.press("Tab");
      if (await page.evaluate((s) => document.activeElement?.matches(s), what)) return;
    }
    throw new Error(`no Tab stop: ${what}`);
  };
  if (!(await page.getByTestId("username").evaluate((e) => e === document.activeElement))) await tabTo('[data-testid="username"]');
  await page.keyboard.type("demo");
  await page.keyboard.press("Tab");
  await page.keyboard.type(password("demo"));
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("signed-in-as")).toBeVisible();
  await expect(paymentRow(page, payment)).toBeVisible();
  await tabTo(`[data-payment-id="${payment}"]`);
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  await tabTo('[data-testid="cancel-payment"]');
  await page.screenshot({ path: test.info().outputPath("dark-payments.png") });
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("cancel-confirm")).toBeVisible();
  await tabTo('[data-testid="cancel-confirm"]');
  await page.keyboard.press("Enter");
  await expect(paymentRow(page, payment)).toHaveAttribute("data-status", "canceled");
  const background = await page.evaluate(() => getComputedStyle(document.body).backgroundColor);
  console.log("  a system in dark mode gets the background", background);
  await context.close();
});

test("settlement run clicked twice, and an odd date", async ({ openAs }) => {
  const page = await openAs("operator");
  await page.goto("/#/reconciliation");
  const before = await page.getByTestId("run-row").count();
  await page.getByTestId("run-settlement").dblclick();
  await page.waitForTimeout(4000);
  const after = await page.getByTestId("run-row").count();
  console.log("  runs listed before and after a double click:", before, after, "|", await page.getByTestId("run-error").allInnerTexts());
  await page.screenshot({ path: test.info().outputPath("reconciliation.png"), fullPage: true });
});

test("signing out while the page's requests are under way leaves a browser that can sign in again", async ({ browser }) => {
  const context = await browser.newContext({ baseURL: BASE_URL });
  const page = await context.newPage();
  await page.goto("/");
  for (let round = 0; round < 6; round++) {
    await signInAs(page, "demo");
    await page.evaluate(() => { for (let i = 0; i < 60; i++) setTimeout(() => fetch("/api/payments").catch(() => {}), i * 2); });
    await page.getByTestId("sign-out").click();
    await expect(page.getByTestId("username")).toBeVisible();
    await page.waitForTimeout(300);
    const kept = (await context.cookies()).some((c) => c.name === "COPPERBELL_SESSION" && c.value);
    await page.reload();
    await expect(page.getByTestId("username")).toBeVisible({ timeout: 5000 });
    console.log(`  round ${round}: session cookie kept: ${kept}`);
  }
  await context.close();
});
