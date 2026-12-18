import { randomBytes } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { by, left } from "../support/api";
import { BASE_URL, secret } from "../support/env";
import { expect, test } from "../support/fixtures";
import { actAs, BooksPage, OutsidePage, WalletPage, type Fault } from "../support/page";
import { networkSignature, wrong } from "../support/signing";
import { checked, number } from "../support/stack";

// ACCEPTANCE.md J8. The network repeats itself, forgets, and gets a sum wrong.

test("J8 the network repeats itself, forgets, and gets a sum wrong", async ({ journey, world, api, openAs }) => {
  const ada = await journey.person("Ada");
  const page = await openAs(ada);
  const wallet = new WalletPage(page);
  const outside = new OutsidePage(page);
  let overcharged = "";

  const topUpWith = async (fault: Fault, amount: string) => {
    await outside.open();
    await outside.set(fault, true);
    await wallet.open();
    await wallet.fillFunding("top-up", amount);
    const pressed = await wallet.press("top-up");
    return { pressed, id: await wallet.made("top-up") };
  };

  await test.step("1. the event is lost, and a top-up of 25.00", async () => {
    const { pressed, id } = await topUpWith("loseNextEvent", "25.00");
    expect((await ada.topUpNow(id)).status, "pending at first").toBe("pending");
    await expect(page.getByTestId("outcome-status")).toHaveText("pending");
    await expect(page.getByTestId("outcome-status")).toHaveText("credited", { timeout: left(pressed + 45_000) });
    console.log(`  credited ${Math.round((Date.now() - pressed) / 1000)} s after pressing`);
    expect((await ada.topUpNow(id)).learnedBy).toBe("lookup");
    expect(await ada.balance()).toBe(2500);
    await wallet.close();
    await outside.open();
    await outside.show(id);
    await expect(outside.record("event", id)).toHaveAttribute("data-state", "lost");
    await outside.sendLostEvents();
    await expect(outside.record("event", id), "the event arrives").toHaveAttribute("data-state", "delivered");
    await sleep(5000); // the worker's next round (1 s) and its question (2 s)
    expect(await ada.balance(), "and the balance stays the same").toBe(2500);
    expect(await ada.story(id)).toEqual(["top_up"]);
  });

  await test.step("2. the event comes twice, under two ids, for a top-up of 10.00", async () => {
    const { pressed, id } = await topUpWith("repeatNextEvent", "10.00");
    await expect(page.getByTestId("outcome-status")).toHaveText("credited", { timeout: left(pressed + 10_000) });
    const events = await by(Date.now() + 10_000, "the network shows two events delivered", async () => {
      const all = (await world.records(id)).events.filter((e) => e.state === "delivered");
      return all.length >= 2 ? all : null;
    });
    expect(new Set(events.map((e) => e.id)).size).toBe(2);
    expect(events).toHaveLength(2);
    await sleep(5000); // the second one wakes the worker too
    expect(await ada.balance(), "credited once").toBe(3500);
    expect(await ada.story(id)).toEqual(["top_up"]);
    await wallet.close();
  });

  await test.step("3. 1.00 too much is charged for a top-up of 10.00", async () => {
    const { pressed, id } = await topUpWith("overchargeNextCard", "10.00");
    overcharged = id;
    await expect(page.getByTestId("outcome-explained")).toContainText("We're looking into it", { timeout: left(pressed + 10_000) });
    expect(await ada.balance(), "nothing is credited").toBe(3500);
    await wallet.close();
    await actAs(page, "operator");
    await page.getByTestId("nav-books").click();
    const row = page.locator(`[data-testid="needs-person-row"][data-reference="${id}"]`);
    await expect(row.getByTestId("there")).toHaveText("11.00");
    await expect(row.getByTestId("here")).toHaveText("10.00");
    expect((await new BooksPage(page).checkNow(journey.serverNow)).unexplained, "unexplained is still 0").toBe(0);
    await expect(page.locator(`[data-testid="difference"][data-reference="${id}"]`)).toHaveAttribute("data-why", "needs_person");
  });

  await test.step("4. an event with a wrong signature", async () => {
    const before = { topUp: await ada.topUpNow(overcharged), movements: await ada.movements() };
    const id = `evt_${randomBytes(12).toString("hex")}`;
    const body = JSON.stringify({ id, type: "charge.succeeded", created: Math.floor(Date.now() / 1000), data: { object: { id: `ch_${randomBytes(12).toString("hex")}`, reference: overcharged, amount: 1000, status: "succeeded" } } });
    const answer = await api.fetch(`${BASE_URL}/webhooks/payments`, { method: "POST", headers: { "Content-Type": "application/json", "Network-Signature": wrong(networkSignature(secret("NETWORK_WEBHOOK_SECRET"), body)) }, data: Buffer.from(body), failOnStatusCode: false });
    expect([answer.status(), (await answer.json()).code]).toEqual([400, "signature-invalid"]);
    await sleep(4000); // longer than an accepted one would take to change something
    expect(number("funding", `SELECT count(*) FROM network_events WHERE id = '${checked(id)}'`), "it isn't kept").toBe(0);
    expect({ topUp: await ada.topUpNow(overcharged), movements: await ada.movements() }, "and nothing changes").toEqual(before);
  });
});
