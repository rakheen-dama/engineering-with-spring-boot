import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { become, holdSeats, ledgerCheck, newEvent, openEvent, seat, sendCrowd, stats } from "../support/frontrow";

// ACCEPTANCE.md J6. Four per customer, however many tabs.

test("J6 four per customer, however many tabs", async ({ page, request }) => {
  const api = new Api(request);
  const event = await newEvent(api, "J6", 3, 10);

  await test.step("1. carol in 20 tabs", async () => {
    const told = await sendCrowd(page, event, { scenario: "many-tabs", buyers: 20, customer: "carol" });
    expect(told).toMatchObject({ held: 4, limitReached: 16, error: 0 });
    expect((await stats(api, event, "carol")).buyer).toMatchObject({ paid: 0, held: 4 });
    expect((await stats(api, event)).seats.held).toBe(4);
  });

  await test.step("2. carol tries a fifth in the UI", async () => {
    await openEvent(page, event, "carol");
    await seat(page, "C10").click();
    const answer = page.waitForResponse((r) => r.url().endsWith("/holds"));
    await page.getByTestId("hold-seats").click();
    const response = await answer;
    expect(response.status()).toBe(422);
    expect((await response.json()).code).toBe("limit-reached");
    await expect(page.getByTestId("refusal")).toHaveText("You have 4 of 4 tickets for this event");
  });

  await test.step("3. bob can hold one", async () => {
    await become(page, "bob");
    await holdSeats(page, ["C10"]);
    await expect(page.getByTestId("order-status")).toHaveText("held");
  });

  await ledgerCheck(api, event);
});
