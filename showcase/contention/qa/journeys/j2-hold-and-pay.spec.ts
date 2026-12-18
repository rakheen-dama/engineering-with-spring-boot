import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { holdSeats, ledgerCheck, newEvent, openEvent, seat, secondsLeft } from "../support/frontrow";

// ACCEPTANCE.md J2. Hold seats, pay, and everyone else sees it.

test("J2 hold seats, pay, and everyone else sees it", async ({ page, request, browser }) => {
  const api = new Api(request);
  const event = await newEvent(api, "J2", 5, 10);
  const bob = await (await browser.newContext()).newPage();
  let order = "";
  let tickets: string[] = [];

  await test.step("1. alice holds A1, A2, A3", async () => {
    await openEvent(page, event, "alice");
    order = await holdSeats(page, ["A1", "A2", "A3"]);
    const left = await secondsLeft(page);
    console.log(`  countdown starts at ${left} s`);
    expect(Math.abs(left - 120)).toBeLessThanOrEqual(2);
    await expect(page.getByTestId("checkout-seats")).toHaveText("A1, A2, A3");
    await page.goto(`/#/event?id=${event}`);
    for (const label of ["A1", "A2", "A3"]) {
      await expect(seat(page, label)).toHaveAttribute("data-state", "held-by-you");
      await expect(seat(page, label)).toHaveAccessibleName(`${label}, held by you`);
    }
  });

  await test.step("2. bob sees them held, and can't hold A2", async () => {
    await openEvent(bob, event, "bob");
    for (const label of ["A1", "A2", "A3"]) await expect(seat(bob, label)).toHaveAttribute("data-state", "held", { timeout: 3_000 });
    await seat(bob, "A2").click();
    const answer = bob.waitForResponse((r) => r.url().endsWith("/holds"));
    await bob.getByTestId("hold-seats").click();
    const response = await answer;
    expect(response.status()).toBe(409);
    const problem = await response.json();
    expect(problem.code).toBe("seat-taken");
    expect(problem.seats).toEqual(["A2"]);
    await expect(bob.getByTestId("refusal")).toHaveText("A2 was just taken");
  });

  await test.step("3. alice pays", async () => {
    await page.getByTestId("open-hold").click();
    await page.getByTestId("pay").click();
    const mine = page.locator(`[data-testid="ticket-order"][data-order-id="${order}"]`);
    await expect(mine.getByTestId("ticket-seat")).toHaveText(["A1", "A2", "A3"]);
    for (const label of ["A1", "A2", "A3"]) await expect(seat(bob, label)).toHaveAttribute("data-state", "sold", { timeout: 3_000 });
    const s = await ledgerCheck(api, event);
    expect([s.seats.sold, s.seats.tickets]).toEqual([3, 3]);
    const paid = await api.get(`/api/orders/${order}?buyer=alice`);
    expect(paid.status).toBe("paid");
    tickets = paid.tickets.map((t: { id: string }) => t.id);
  });

  await test.step("4. paying again answers with the same tickets", async () => {
    await page.goto(`/#/checkout?order=${order}`);
    const answer = page.waitForResponse((r) => r.url().endsWith("/pay"));
    await page.getByTestId("pay").click();
    const response = await answer;
    expect(response.status()).toBe(200);
    expect((await response.json()).order.tickets.map((t: { id: string }) => t.id)).toEqual(tickets);
    expect((await ledgerCheck(api, event)).seats.tickets).toBe(3);
  });
  await bob.context().close();
});
