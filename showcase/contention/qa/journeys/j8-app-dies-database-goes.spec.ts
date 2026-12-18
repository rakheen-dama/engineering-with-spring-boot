import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { database, holdSeats, ledgerCheck, newEvent, openEvent, ready, seat } from "../support/frontrow";
import { service } from "../support/infra";

// ACCEPTANCE.md J8. The app dies mid-checkout, and the database goes away. Both failures come from outside.

test("J8 the app dies mid-checkout, and the database goes away", async ({ page, request }) => {
  const api = new Api(request);
  const app = service("contention", "app");
  const event = await newEvent(api, "J8", 4, 10);
  let order = "";
  let expiresAt = "";

  await test.step("1. alice holds C1 and C2", async () => {
    await openEvent(page, event, "alice");
    order = await holdSeats(page, ["C1", "C2"]);
    expiresAt = (await api.get(`/api/orders/${order}?buyer=alice`)).expiresAt;
  });

  await test.step("2. the app is killed and comes back", async () => {
    app.kill();
    const started = Date.now();
    app.start();
    await eventually(ready, 60_000, "the app is healthy again");
    console.log(`  healthy ${Math.round((Date.now() - started) / 1000)} s after docker start`);
    await page.reload();
    await expect(page.getByTestId("order-id")).toHaveText(order);
    await expect(page.getByTestId("countdown")).toBeVisible();
    expect((await api.get(`/api/orders/${order}?buyer=alice`)).expiresAt).toBe(expiresAt);
    const bob = await api.call("POST", `/api/events/${event}/holds`, { buyer: "bob", seats: ["C1"] });
    expect(bob.status()).toBe(409);
    expect((await bob.json()).code).toBe("seat-taken");
    await page.getByTestId("pay").click();
    await expect(page.locator(`[data-testid="ticket-order"][data-order-id="${order}"]`).getByTestId("ticket-seat")).toHaveText(["C1", "C2"]);
  });

  await page.goto(`/#/event?id=${event}`);
  await expect(seat(page, "C1")).toHaveAttribute("data-state", "sold");
  database.stop();
  try {
    await test.step("3. the database is gone: a banner, not a crash", async () => {
      await expect(page.getByTestId("error-banner")).toContainText("503", { timeout: 10_000 });
      await expect(page.getByTestId("error-banner-detail")).toHaveText("the database is unavailable");
      await expect(page.getByTestId("event-title")).toBeVisible();
      expect(await ready()).toBe(false);
      await page.getByTestId("behind-the-scenes-toggle").click();
      const failed = page.getByTestId("request-log-row").filter({ hasText: `/api/events/${event}` }).filter({ hasText: "503" }).first();
      await expect(failed).toBeVisible();
      await expect(failed.getByTestId("trace-link")).toBeVisible();
    });
  } finally {
    database.start();
  }

  await test.step("4. it comes back by itself", async () => {
    await eventually(ready, 60_000, "readiness is UP again");
    await expect(page.getByTestId("error-banner")).toHaveCount(0, { timeout: 15_000 });
    const s = await ledgerCheck(api, event);
    expect([s.seats.sold, s.seats.tickets]).toEqual([2, 2]);
    const paid = await api.get(`/api/orders/${order}?buyer=alice`);
    expect(paid.tickets.map((t: { seat: string }) => t.seat)).toEqual(["C1", "C2"]);
  });
});
