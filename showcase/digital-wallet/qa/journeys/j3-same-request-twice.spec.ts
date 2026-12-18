import { by } from "../support/api";
import { expect, test } from "../support/fixtures";
import { WalletPage } from "../support/page";
import { freshKey } from "../support/people";
import { atOnce } from "../support/together";

// ACCEPTANCE.md J3. The same request, twice.

test("J3 the same request, twice", async ({ journey, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben", 5000)]);
  const page = await openAs(ada);
  const wallet = new WalletPage(page);
  const payments = async () => (await ada.movements()).filter((m) => m.kind === "transfer").length;

  await test.step("1. a double click on Send for 5.00", async () => {
    await wallet.fillSend(ben.handle, "5.00");
    await page.getByTestId("send-submit").dblclick();
    await expect(page.getByTestId("send-said")).toContainText("Paid at");
    await wallet.close();
    expect(await payments(), "one movement").toBe(1);
    expect(await ada.balance()).toBe(9500);
  });

  await test.step("2. the server gets the next one, and its answer is dropped", async () => {
    let dropped: any;
    await page.route("**/api/transfers", async (route) => {
      if (dropped) return route.continue();
      dropped = await (await route.fetch()).json();
      return route.abort("connectionreset");
    });
    await wallet.send(ben.handle, "5.00");
    await expect(page.getByTestId("send-unanswered")).toContainText("We didn't get an answer");
    expect(await payments(), "the server did it").toBe(2);
    await page.getByTestId("send-submit").click();
    const at = dropped.movement.occurredAt.slice(11, 19);
    await expect(page.getByTestId("send-said")).toHaveText(`Already paid at ${at}, not paid twice`);
    await wallet.close();
    expect(await payments(), "one movement").toBe(2);
    expect(await ada.balance()).toBe(9000);
    await page.unroute("**/api/transfers");
  });

  const key = freshKey();
  await test.step("3. five copies of one transfer at once, with the same key", async () => {
    const one = ada.prepareTransfer(ben, 700, key);
    const answers = await atOnce(Array(5).fill(one));
    expect(answers.map((a) => a.status).sort()).toEqual([200, 200, 200, 200, 201]);
    expect(new Set(answers.map((a) => a.body.movement.id)).size, "all with the same movement").toBe(1);
    expect(await payments()).toBe(3);
    expect([await ada.balance(), await ben.balance()], "the money moved once").toEqual([8300, 6700]);
  });

  await test.step("4. that key for another amount; Ben's own use of it; no key at all", async () => {
    const another = await ada.transfer(ben, 800, key);
    expect([another.status(), (await another.json()).code]).toEqual([422, "idempotency-key-reused"]);
    const bens = await ben.transfer(ada, 100, key);
    expect(bens.status()).toBe(201);
    const without = await ada.send(ada.prepare("/api/transfers", { to: ben.handle, amount: 100 }));
    expect(without.status()).toBe(400);
    expect([await ada.balance(), await ben.balance()], "only Ben's moved money").toEqual([8400, 6600]);
  });

  await test.step("5. a transfer with the key of a top-up's own credit", async () => {
    const started = Date.now();
    const topUp = await ada.startTopUp(2500);
    const transfer = await ada.transfer(ben, 300, `top-up:${topUp.id}`);
    expect(transfer.status()).toBe(201);
    const { movement } = await transfer.json();
    await by(started + 10_000, "the top-up is credited", async () => (await ada.topUpNow(topUp.id)).status === "credited");
    const credit = (await ada.movements()).find((m) => m.reference === topUp.id);
    expect(Date.parse(movement.occurredAt), "the transfer came before the credit").toBeLessThan(Date.parse(credit.occurredAt));
    expect(await ada.balance()).toBe(8400 + 2500 - 300);
    await page.getByTestId("wallet-refresh").click(); // paid through the API: an idle page doesn't ask by itself
    await wallet.has(10_600);
  });
});
