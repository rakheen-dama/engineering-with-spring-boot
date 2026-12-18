import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { holdSeats, ledgerCheck, newEvent, openEvent, secondsLeft } from "../support/frontrow";

// ACCEPTANCE.md J7. A hold runs out (about 2 minutes: the local hold time).

test("J7 a hold runs out", async ({ page, request }) => {
  const api = new Api(request);
  const event = await newEvent(api, "J7", 4, 10, 5);
  let order = "";

  await test.step("1. alice holds B1, B2 and 2 standing", async () => {
    await openEvent(page, event, "alice");
    order = await holdSeats(page, ["B1", "B2"], 2);
    expect(Math.abs((await secondsLeft(page)) - 120)).toBeLessThanOrEqual(2);
    await expect(page.getByTestId("checkout-standing")).toHaveText("2");
  });

  await test.step("2. the countdown ends", async () => {
    await expect(page.getByTestId("expired")).toBeVisible({ timeout: 125_000 });
    await expect(page.getByTestId("expired")).toContainText(/Your hold expired at \d\d:\d\d:\d\d, the seats are back on sale/);
    await expect(page.getByTestId("pay")).toBeDisabled();
    const pay = await api.call("POST", `/api/orders/${order}/pay`, { buyer: "alice" });
    expect(pay.status()).toBe(409);
    expect((await pay.json()).code).toBe("hold-expired");
    expect((await ledgerCheck(api, event)).orders.tickets).toBe(0);
  });

  await test.step("3. others take what it held", async () => {
    const hold = async (buyer: string, body: object) => {
      const r = await api.call("POST", `/api/events/${event}/holds`, { buyer, ...body });
      expect(r.status(), `${buyer}: ${await r.text()}`).toBe(201);
    };
    await hold("bob", { seats: ["B1", "B2"] });
    await hold("carol", { standing: 4 });
    await hold("dave", { standing: 1 });
    expect((await ledgerCheck(api, event)).standing.held).toBe(5);
  });

  await test.step("4. alice's lapsed hold doesn't count toward her limit", async () => {
    await openEvent(page, event, "alice");
    await holdSeats(page, ["D1", "D2", "D3", "D4"]);
    await expect(page.getByTestId("checkout-seats")).toHaveText("D1, D2, D3, D4");
  });

  await ledgerCheck(api, event);
});
