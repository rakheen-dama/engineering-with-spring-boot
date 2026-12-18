import { by } from "../support/api";
import { expect, test } from "../support/fixtures";
import { WalletPage } from "../support/page";
import type { Someone } from "../support/people";

// ACCEPTANCE.md J7. Nobody is listening; money still moves. Triggered from outside.

test("J7 nobody is listening; money still moves", async ({ journey, openAs }) => {
  test.setTimeout(7 * 60_000);
  const [ada, ben] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben")]);
  const page = await openAs(ada);
  const wallet = new WalletPage(page);
  const sent: string[] = [];
  const outbox = page.getByTestId("outbox");
  await expect(page.getByTestId("bell")).toHaveAttribute("data-service", "ok");
  await page.getByTestId("behind-the-scenes-toggle").click();

  /** Four through the API and one on the page, each within 2 s. */
  const five = async (from: Someone, to: Someone) => {
    for (let i = 0; i < 4; i++) {
      const began = Date.now();
      sent.push(await from.pay(to, 100 + sent.length, `J7 no. ${sent.length + 1}`));
      expect(Date.now() - began, `payment ${sent.length} is done within 2 s`).toBeLessThanOrEqual(2000);
    }
    const pressed = await wallet.send(to.handle, "1.50", `J7 no. ${sent.length + 1}`);
    const result = page.getByTestId("send-result");
    await expect(result).toBeVisible({ timeout: Math.max(1, pressed + 2000 - Date.now()) });
    sent.push((await result.getAttribute("data-movement-id"))!);
    await wallet.close();
  };

  await test.step("1. notification-service is stopped, and Ada pays Ben five times", async () => {
    journey.stop("notification-service");
    await five(ada, ben);
    await expect(page.getByTestId("bell")).toHaveAttribute("data-service", "unavailable", { timeout: 30_000 });
    await expect(page.getByTestId("bell")).toContainText("unavailable");
    const all = 10_000 - (await ben.balance());
    await wallet.has(all);
    await expect(page.locator(`[data-testid="movement-row"][data-movement-id="${sent.at(-1)}"]`)).toBeVisible();
    await expect(page.getByRole("alert"), "nothing else complains").toHaveCount(0);
    await expect(outbox, "they are with Kafka").toHaveAttribute("data-waiting", "0", { timeout: 15_000 });
  });

  await test.step("2. Kafka is killed as well, and she pays five times more", async () => {
    journey.kill("kafka");
    await five(ada, ben);
    expect(await journey.ready("wallet-service"), "wallet-service stays ready").toBe(true);
    await expect(outbox).toHaveAttribute("data-waiting", "5");
    await expect(page.getByTestId("fact-outbox")).toContainText("5 waiting in the outbox");
    expect((await ada.get("/api/outbox")).waiting).toBe(5);
  });

  await test.step("3. Kafka is back, then notification-service", async () => {
    const started = Date.now();
    journey.start("kafka");
    journey.start("notification-service");
    const told = await by(started + 120_000, "Ben has been told of all ten", async () => {
      const all = (await ben.notifications()).filter((n) => n.kind === "transfer");
      return all.length >= 10 ? all : null;
    }, 1000);
    console.log(`  told ${Math.round((Date.now() - started) / 1000)} s after Kafka's start`);
    expect(told.map((n) => n.movementId).reverse(), "exactly these ten, in the order they happened").toEqual(sent);
    expect(told.map((n) => /J7 no\. (\d+)/.exec(n.text)?.[1]).reverse()).toEqual(Array.from({ length: 10 }, (_, i) => String(i + 1)));
    await expect(outbox).toHaveAttribute("data-waiting", "0");
    await expect(page.getByTestId("bell")).toHaveAttribute("data-service", "ok", { timeout: 15_000 });
    expect((await ben.notifications()).filter((n) => n.kind === "transfer"), "and no more come").toHaveLength(10);
  });
});
