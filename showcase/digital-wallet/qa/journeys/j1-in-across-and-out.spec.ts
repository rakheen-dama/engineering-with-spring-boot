import { by, left } from "../support/api";
import { expect, test } from "../support/fixtures";
import { actAs, link, openAccount, WalletPage } from "../support/page";
import { freshHandle } from "../support/people";

// ACCEPTANCE.md J1. Money in, across and out.

test("J1 money in, across and out", async ({ journey, openAs }) => {
  const page = await openAs(null);
  const wallet = new WalletPage(page);
  const handle = freshHandle("ada");
  await openAccount(page, { handle, name: "Ada", kind: "person" });
  await link(page, "test-card");
  await link(page, "test-bank");
  const ada = await journey.joined(handle);
  const [ben, carol] = await Promise.all([journey.person("Ben"), journey.person("Carol")]);
  let payment = "";

  await test.step("1. Ada tops up 100.00 with the working card", async () => {
    await wallet.has(0);
    await wallet.fillFunding("top-up", "100.00");
    const pressed = await wallet.press("top-up");
    const id = await wallet.made("top-up");
    expect((await ada.topUpNow(id)).status, "pending at first").toBe("pending");
    await expect(wallet.outcome).toHaveAttribute("data-status", "pending");
    await wallet.has(0);
    await wallet.close();
    await wallet.has(10_000, left(pressed + 10_000));
    await expect(wallet.funding(id)).toHaveAttribute("data-status", "credited");
    expect(await ada.balance()).toBe(10_000);
  });

  await test.step("2. she sends Ben 30.00 with a note", async () => {
    await wallet.send(ben.handle, "30.00", "Half of dinner");
    await expect(page.getByTestId("send-said")).toContainText("Paid at");
    expect([await ada.balance(), await ben.balance()], "at once").toEqual([7000, 3000]);
    await wallet.has(7000);
    payment = (await page.getByTestId("send-result").getAttribute("data-movement-id"))!;
    await page.getByTestId("send-movement").click();
    await expect(page.getByTestId("entry-amount")).toHaveText(["−30.00", "+30.00"]);
    await expect(page.getByTestId("entries-sum")).toHaveText("0.00");
    await expect(page.getByTestId("story-note")).toHaveText("Half of dinner");
  });

  await test.step("3. Ben cashes out 20.00", async () => {
    await actAs(page, ben);
    await wallet.has(3000);
    await wallet.fillFunding("cash-out", "20.00");
    const pressed = await wallet.press("cash-out");
    const id = await wallet.made("cash-out");
    expect(await ben.balance(), "at once").toBe(1000);
    await wallet.has(1000);
    await expect(wallet.outcome).toHaveAttribute("data-status", "paid", { timeout: left(pressed + 10_000) });
    const paid = Date.now();
    const told = await by(paid + 5000, "Ben was told of the payment, the cash-out and its arrival", async () => {
      const all = await ben.notifications();
      return all.length >= 3 ? all : null;
    });
    expect(told.map((n) => n.kind).reverse(), "once each").toEqual(["transfer", "cash_out_hold", "cash_out_paid"]);
    for (const n of told) expect(Date.parse(n.storedAt) - Date.parse(n.occurredAt), `"${n.text}" within 5 s`).toBeLessThanOrEqual(5000);
    const movements = (await ben.movements()).map((m) => m.id);
    expect(told.map((n) => n.movementId)).toEqual(movements);
    expect(told.at(-1).movementId).toBe(payment);
    expect(await ben.story(id)).toEqual(["cash_out_hold", "cash_out_paid"]);
    await wallet.close();
    await page.getByTestId("bell").click();
    await expect(page.getByTestId("notification")).toHaveText([/has been paid to your bank/, /is on hold for your cash-out/, /Ada paid you 30\.00/]);
    await page.keyboard.press("Escape");
  });

  await test.step("4. a declined card, and more than she has", async () => {
    await actAs(page, ada);
    await link(page, "test-card-declined");
    const declined = (await ada.get("/api/payment-methods")).items.find((m: any) => m.last4 === "0002").id;
    await wallet.fillFunding("top-up", "50.00", declined);
    const pressed = await wallet.press("top-up");
    await expect(page.getByTestId("outcome-status")).toHaveText("declined", { timeout: left(pressed + 10_000) });
    await wallet.close();
    expect(await ada.balance()).toBe(7000);
    await wallet.has(7000);
    const answered = page.waitForResponse("**/api/transfers");
    await wallet.send(ben.handle, "70.01");
    expect((await answered).status()).toBe(422);
    await expect(page.getByTestId("send-error-detail")).toHaveText("You have 70.00");
    await wallet.close();
    expect(await ada.balance()).toBe(7000);
  });

  await test.step("5. Carol opens Ada's payment by its address, then Books", async () => {
    await actAs(page, carol);
    const movement = page.waitForResponse(`**/api/movements/${payment}`);
    await page.goto(`/movements/${payment}`);
    expect((await movement).status()).toBe(404);
    await expect(page.getByTestId("story-error")).toContainText("404");
    await expect(page.getByTestId("entry")).toHaveCount(0);
    const books = page.waitForResponse("**/api/books/ledger");
    await page.goto("/books");
    expect((await books).status()).toBe(403);
    await expect(page.getByTestId("books-error")).toContainText("403");
    await expect(page.getByTestId("check-now")).toHaveCount(0);
  });
});
