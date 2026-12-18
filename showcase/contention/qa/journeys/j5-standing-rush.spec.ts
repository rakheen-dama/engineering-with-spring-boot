import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { ledgerCheck, newEvent, openEvent, sendCrowd } from "../support/frontrow";

// ACCEPTANCE.md J5. The standing-tier rush.

test("J5 the standing-tier rush", async ({ page, request }) => {
  const api = new Api(request);
  const event = await newEvent(api, "J5", 0, 0, 10);

  await test.step("2. 50 buyers for 10 tickets, paying at once", async () => {
    const told = await sendCrowd(page, event, { scenario: "standing-rush", buyers: 50, quantity: 1 });
    expect(told).toMatchObject({ held: 10, soldOut: 40, error: 0, paid: 10 });
    const s = await ledgerCheck(api, event);
    expect(s.standing).toMatchObject({ tickets: 10, onHand: 0, held: 0 });
    expect(s.standing.pool).toBeLessThanOrEqual(s.standing.poolCap);
  });

  await test.step("3. alice is told it is sold out", async () => {
    await openEvent(page, event, "alice");
    await expect(page.getByTestId("standing-left")).toHaveText("left: 0 of 10");
    const answer = page.waitForResponse((r) => r.url().endsWith("/holds"));
    await page.getByTestId("hold-standing").click();
    const response = await answer;
    expect(response.status()).toBe(409);
    expect((await response.json()).code).toBe("sold-out");
    await expect(page.getByTestId("refusal")).toHaveText("Standing is sold out");
  });

  await ledgerCheck(api, event);
});
