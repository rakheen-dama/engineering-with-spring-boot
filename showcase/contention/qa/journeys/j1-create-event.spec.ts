import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { ledgerCheck, unique } from "../support/frontrow";

// ACCEPTANCE.md J1. Organiser creates an event.

test("J1 organiser creates an event", async ({ page, request }) => {
  const api = new Api(request);
  const name = unique("J1 Quartet");
  let event = 0;

  await test.step("1. 10 rows of 20 seats and 500 standing", async () => {
    await page.goto("/#/events");
    await page.getByTestId("create-event").click();
    await page.getByTestId("event-name-input").fill(name);
    await page.getByTestId("event-rows-input").fill("10");
    await page.getByTestId("event-seatsPerRow-input").fill("20");
    await page.getByTestId("event-standing-input").fill("500");
    await page.getByTestId("save-event").click();

    await expect(page.getByTestId("event-title")).toHaveText(name);
    event = Number(new URL(page.url()).hash.split("id=")[1]);
    await expect(page.getByTestId("seat-row")).toHaveCount(10);
    await expect(page.locator("[data-seat]")).toHaveCount(200);
    await expect(page.locator('[data-seat][data-state="available"]')).toHaveCount(200);
    await expect(page.getByTestId("seat-row").first().locator("[data-seat]")).toHaveCount(20);
    await expect(page.getByTestId("standing-left")).toHaveText("left: 500 of 500");

    await page.getByTestId("nav-events").click();
    const row = page.locator(`[data-testid="event-row"][data-event-id="${event}"]`);
    await expect(row.getByTestId("event-name")).toHaveText(name);
    await expect(row.getByTestId("event-size")).toHaveText("200 seats, 500 standing");
  });

  await test.step("2. No seats and no standing tier: 400 naming the field, no event", async () => {
    const nothing = unique("J1 Nothing");
    await page.getByTestId("create-event").click();
    await page.getByTestId("event-name-input").fill(nothing);
    await page.getByTestId("event-rows-input").fill("0");
    await page.getByTestId("event-standing-input").fill("0");
    const answer = page.waitForResponse((r) => r.request().method() === "POST" && r.url().endsWith("/api/events"));
    await page.getByTestId("save-event").click();
    const response = await answer;
    expect(response.status()).toBe(400);
    expect(response.headers()["content-type"]).toContain("application/problem+json");
    expect((await response.json()).errors[0].field).toBe("rows");
    await expect(page.getByTestId("event-rows-input")).toHaveAttribute("aria-invalid", "true");
    await expect(page.getByTestId("create-event-error")).toContainText("rows");
    const events = await api.get<{ name: string }[]>("/api/events?limit=200");
    expect(events.map((e) => e.name)).not.toContain(nothing);
  });

  await ledgerCheck(api, event);
});
