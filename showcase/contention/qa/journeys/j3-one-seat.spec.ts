import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { ledgerCheck, newEvent, sendCrowd } from "../support/frontrow";

// ACCEPTANCE.md J3. Fifty buyers, one seat; then a thousand over the whole event.

test("J3 fifty buyers, one seat", async ({ page, request }) => {
  const api = new Api(request);
  const event = await newEvent(api, "J3", 10, 20);

  await test.step("1. 50 buyers for A5", async () => {
    const told = await sendCrowd(page, event, { scenario: "same-seat", buyers: 50, seat: "A5" });
    expect(told).toMatchObject({ held: 1, taken: 49, error: 0 });
    await expect(page.getByTestId("db-held")).toHaveText("1");
    await expect(page.getByTestId("db-held-orders")).toHaveText("1");
    const map = await api.get(`/api/events/${event}`);
    expect(map.seats.filter((s: { state: string }) => s.state === "held").map((s: { label: string }) => s.label)).toEqual(["A5"]);
  });

  await test.step("2. 1,000 buyers over the whole event, paying at once", async () => {
    const told = await sendCrowd(page, event, { scenario: "whole-event", buyers: 1000 });
    expect(told.error).toBe(0);
    expect(told.held + told.taken).toBe(1000);
    expect(told.paid).toBe(told.held);
    await expect(page.getByTestId("db-sold-twice")).toHaveText("0");
    await expect(page.getByTestId("db-tickets")).toHaveText(String(told.paid));
    const s = await ledgerCheck(api, event);
    console.log(`  sold ${s.seats.sold}, tickets ${s.seats.tickets}, sold twice ${s.seats.soldTwice}`);
    expect(s.seats.tickets).toBe(told.paid);
  });
});
