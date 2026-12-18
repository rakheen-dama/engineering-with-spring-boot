import { by } from "../support/api";
import { APPROVED } from "../support/cards";
import { openPayment } from "../support/dashboard";
import { expect, test } from "../support/fixtures";
import { group, sql } from "../support/stack";

// ACCEPTANCE.md J8. Every change is delivered twice; the ledger doesn't move. Triggered from outside.

const SERVICE = "reconciliation-service"; // its consumer group has the same name

test("J8 every change is delivered twice; the ledger doesn't move", async ({ demo, operator, merchant, journey, openAs }) => {
  test.setTimeout(8 * 60_000);
  const dashboard = await openAs("demo");
  const finance = await openAs("operator");
  const books = async () => {
    const { accounts, totals, journals } = await operator.get("/api/operator/ledger");
    return { balance: await demo.get("/api/balance"), accounts, totals, journals, historyRows: Number(sql("reconciliation", "SELECT count(*) FROM history")[0][0]) };
  };
  let noted: Awaited<ReturnType<typeof books>>;
  let payment = "";

  await test.step("1. three payments, and the books noted", async () => {
    const before = await demo.balance();
    for (const amount of [1510, 1520, 1530]) payment = journey.payment((await merchant.pay(amount, "J8", APPROVED)).payment);
    await by(Date.now() + 30_000, "the balance includes them", async () => (await demo.balance()) === before + 1510 + 1520 + 1530);
    await by(Date.now() + 30_000, "every change has been read", async () => {
      const { partitions, lag, unknown } = group.offsets(SERVICE);
      return partitions > 0 && lag === 0 && unknown === 0;
    }, 1000);
    noted = await books();
    expect(noted.totals.every((t: any) => t.amount === 0)).toBe(true);
  });

  await test.step("2. stopped, rewound, started", async () => {
    journey.stop(SERVICE);
    await finance.getByTestId("runs-refresh").click();
    await expect(finance.getByTestId("error-banner")).toBeVisible({ timeout: 20_000 });
    await openPayment(dashboard, payment);
    await expect(dashboard.getByTestId("details-status")).toHaveText("succeeded");
    await expect(dashboard.getByTestId("payment-row").first()).toBeVisible();
    group.rewind(SERVICE);
    expect(group.offsets(SERVICE).lag, "there is something to read again").toBeGreaterThan(0);
    journey.start(SERVICE);
  });

  await test.step("3. read again, and nothing moved", async () => {
    const started = Date.now();
    await by(started + 120_000, "the group has read everything again", async () => {
      if (!(await journey.ready(SERVICE))) return false;
      const { partitions, lag, unknown } = group.offsets(SERVICE);
      return partitions > 0 && lag === 0 && unknown === 0;
    }, 1000);
    expect(await books()).toEqual(noted);
    await finance.getByTestId("nav-ledger").click();
    await expect(finance.getByTestId("ledger-balanced")).toHaveText("adds up to zero");
  });
});
