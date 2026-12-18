import type { Page } from "@playwright/test";
import { by } from "../support/api";
import { APPROVED } from "../support/cards";
import { findRow } from "../support/dashboard";
import { expect, test } from "../support/fixtures";

// ACCEPTANCE.md J6. The settlement file disagrees with us.

const DAY = 24 * 60 * 60_000;
const MARGIN = 5 * 60_000;

/** How long to wait before starting: the settlement day must not change under the journey. */
function untilSafe(now = Date.now()): number {
  const intoDay = now % DAY;
  if (intoDay < MARGIN) return MARGIN - intoDay;
  return intoDay > DAY - MARGIN ? DAY - intoDay + MARGIN : 0;
}

test("J6 the settlement file disagrees with us", async ({ operator, merchant, journey, openAs }) => {
  const wait = untilSafe();
  test.setTimeout(6 * 60_000 + wait);
  if (wait) await new Promise((r) => setTimeout(r, wait));
  const page = await openAs("operator");
  const paid: Record<"eleven" | "twelve" | "thirteen", { payment: string; attempt: string }> = {} as any;

  const discrepancies = async (payment: string) => (await operator.all("/api/operator/discrepancies?state=all")).filter((d) => d.paymentIntent === payment);
  const openItem = async (payment: string) => (await operator.all("/api/operator/ledger/open-items")).filter((i) => i.paymentIntent === payment).map((i) => i.amount);
  const journals = async () => Promise.all(Object.values(paid).map(async (p) => (await operator.all(`/api/operator/ledger/journals?reference=${p.attempt}`)).length));
  const settlementOf = async (payment: string, act: (record: ReturnType<Page["locator"]>) => Promise<void>, says: string) => {
    await page.goto(`/#/outside?payment=${payment}`);
    const record = page.locator(`[data-testid="network-record"][data-payment-id="${payment}"]`);
    await act(record);
    await expect(record.getByTestId("settlement-says")).toHaveText(says);
  };
  const runToday = async () => {
    await page.goto("/#/reconciliation");
    await page.getByTestId("runs-refresh").click();
    const before = (await operator.get("/api/operator/settlement-runs")).items[0]?.id;
    await expect(page.getByTestId("run-settlement")).toContainText("Run today's file");
    await page.getByTestId("run-settlement").click();
    const clicked = Date.now();
    const run = await by(clicked + 15_000, "the run is listed, and done", async () => {
      const [newest] = (await operator.get("/api/operator/settlement-runs")).items;
      return newest && newest.id !== before && newest.state !== "running" ? newest : null;
    });
    expect([run.state, run.error]).toEqual(["done", null]);
    await expect(page.locator(`[data-testid="run-row"][data-run-id="${run.id}"]`)).toHaveAttribute("data-state", "done");
  };
  const discrepancyRow = (payment: string) => page.locator(`[data-testid="discrepancy-row"][data-payment-id="${payment}"]`);
  const show = async (state: "open" | "closed", payment: string) => {
    await page.getByTestId("discrepancies-state").selectOption(state);
    await page.getByTestId("discrepancies-refresh").click();
    return findRow(page, page.getByTestId("discrepancy-row"), discrepancyRow(payment), "discrepancies");
  };

  await test.step("1. three payments; the network settles two of them its own way", async () => {
    paid.eleven = await merchant.pay(1100, "J6 eleven", APPROVED);
    paid.twelve = await merchant.pay(1200, "J6 twelve", APPROVED);
    paid.thirteen = await merchant.pay(1300, "J6 thirteen", APPROVED);
    Object.values(paid).forEach((p) => journey.payment(p.payment));
    await settlementOf(paid.twelve.payment, (r) => r.getByTestId("leave-out").click(), "left out");
    await settlementOf(paid.thirteen.payment, async (r) => {
      await r.getByTestId("settle-amount").fill("12.50");
      await r.getByTestId("settle-as").click();
    }, "yes, as $12.50");
  });

  await test.step("2. today's file: two discrepancies, two open items", async () => {
    await page.waitForTimeout(40_000); // the local margin is 30 s: a younger payment is left for the next file
    await runToday();
    const missing = await show("open", paid.twelve.payment);
    await expect(missing.getByTestId("discrepancy-kind")).toHaveText("missing at network");
    const mismatch = await show("open", paid.thirteen.payment);
    await expect(mismatch.getByTestId("discrepancy-kind")).toHaveText("amount mismatch");
    await expect(mismatch.getByTestId("discrepancy-ours")).toContainText("$13.00");
    await expect(mismatch.getByTestId("discrepancy-theirs")).toContainText("$12.50");
    expect(await discrepancies(paid.eleven.payment)).toEqual([]);

    await page.getByTestId("nav-ledger").click();
    const items = page.getByTestId("open-item");
    const item = (payment: string) => page.locator(`[data-testid="open-item"][data-payment-id="${payment}"]`);
    await expect((await findRow(page, items, item(paid.twelve.payment), "open-items")).getByTestId("open-item-amount")).toHaveText("+$12.00");
    await expect((await findRow(page, items, item(paid.thirteen.payment), "open-items")).getByTestId("open-item-amount")).toHaveText("+$0.50");
    expect(await openItem(paid.eleven.payment)).toEqual([]);
    await expect(page.locator('[data-testid="ledger-total"][data-currency="usd"]')).toHaveText("$0.00");
  });

  await test.step("3. the same file again changes nothing", async () => {
    const before = await journals();
    await runToday();
    expect(await discrepancies(paid.eleven.payment)).toHaveLength(0);
    expect(await discrepancies(paid.twelve.payment)).toHaveLength(1);
    expect(await discrepancies(paid.thirteen.payment)).toHaveLength(1);
    expect(await journals()).toEqual(before);
  });

  await test.step("4. one is found in a later file, one is reviewed", async () => {
    await settlementOf(paid.twelve.payment, (r) => r.getByTestId("put-back").click(), "yes, as approved");
    await runToday();
    const closed = await show("closed", paid.twelve.payment);
    await expect(closed.getByTestId("discrepancy-closed-because")).toHaveText("found in a later file");
    expect(await openItem(paid.twelve.payment)).toEqual([]);

    const row = await show("open", paid.thirteen.payment);
    await row.getByTestId("review").click();
    await page.getByTestId("review-note").fill("J6: the network confirmed 12.50");
    await page.getByTestId("review-save").click();
    await expect(row.getByTestId("discrepancy-review")).toContainText("J6: the network confirmed 12.50");
    await expect(row.getByTestId("discrepancy-review")).toContainText("operator");
    expect(await openItem(paid.thirteen.payment), "reviewing moves no money").toEqual([50]);
  });
});
