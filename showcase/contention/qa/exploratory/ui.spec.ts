import { expect, test, type Page } from "@playwright/test";
import { Api } from "../support/api";
import { become, holdSeats, ledgerCheck, newEvent, openEvent, seat, stats } from "../support/frontrow";

// Exploratory (QA 2026-12-18): what people really do to a checkout. npx playwright test -c exploratory ui.spec.ts

const watch = (page: Page) => {
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(String(e)));
  return errors;
};

test("double click on Hold and on Pay: one order, one set of tickets", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request), event = await newEvent(api, "dbl", 2, 10, 10);
  let holds = 0, pays = 0;
  page.on("request", (r) => { if (r.method() === "POST") { if (r.url().endsWith("/holds")) holds++; if (r.url().endsWith("/pay")) pays++; } });
  await openEvent(page, event, "alice");
  await page.getByTestId("hold-standing").dblclick();
  await expect(page.getByTestId("countdown")).toBeVisible();
  expect((await stats(api, event, "alice")).buyer).toMatchObject({ held: 1 });
  await page.getByTestId("pay").dblclick();
  await expect(page.getByTestId("ticket-order").first()).toBeVisible();
  const s = await ledgerCheck(api, event);
  console.log(`  holds sent ${holds}, pays sent ${pays}, tickets ${s.standing.tickets}`);
  expect([holds, s.standing.tickets]).toEqual([1, 1]);
  expect(errors).toEqual([]);
});

test("two tabs, one buyer: pay in one, release in the other", async ({ context, request }) => {
  const api = new Api(request), event = await newEvent(api, "tabs", 2, 10);
  const one = await context.newPage(), two = await context.newPage();
  await openEvent(one, event, "alice");
  const order = await holdSeats(one, ["A1", "A2"]);
  await two.goto(`/#/checkout?order=${order}`);
  await expect(two.getByTestId("release")).toBeEnabled();
  await Promise.all([one.getByTestId("pay").click(), two.getByTestId("release").click()]);
  await expect(two.getByTestId("order-status")).toHaveText(/paid|released/, { timeout: 6000 });
  const status = (await api.get(`/api/orders/${order}?buyer=alice`)).status;
  await expect(two.getByTestId("order-status")).toHaveText(status, { timeout: 6000 });
  console.log(`  ${status}; tab two says: ${await two.getByTestId("refusal").allTextContents()}; tab one at ${new URL(one.url()).hash}`);
  expect((await ledgerCheck(api, event)).seats.sold).toBe(status === "paid" ? 2 : 0);
});

test("switching buyer mid-checkout, reload, back", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request), event = await newEvent(api, "switch", 2, 10);
  await openEvent(page, event, "alice");
  const order = await holdSeats(page, ["A1"]);
  await become(page, "bob");
  await expect(page.getByTestId("error-banner")).toContainText("belongs to someone else");
  await expect(page.getByTestId("pay")).toHaveCount(0);
  await become(page, "alice");
  await page.reload();
  await expect(page.getByTestId("order-id")).toHaveText(order);
  await page.getByTestId("pay").click();
  await expect(page.getByTestId("ticket-order").first()).toBeVisible();
  await page.goBack();
  await expect(page.getByTestId("order-status")).toHaveText("paid");
  await page.goBack();
  await expect(seat(page, "A1")).toHaveAttribute("data-state", "sold");
  await expect(page.getByTestId("selection")).toHaveText(/Click up to/);
  await ledgerCheck(api, event);
  expect(errors).toEqual([]);
});

test("a selection doesn't follow to another event", async ({ page, request }) => {
  const api = new Api(request), a = await newEvent(api, "sel a", 2, 10), b = await newEvent(api, "sel b", 2, 10);
  await openEvent(page, a, "alice");
  await seat(page, "A1").click();
  await page.goto(`/#/event?id=${b}`);
  await expect(page.getByTestId("event-title")).toContainText("sel b");
  await expect(page.getByTestId("hold-seats")).toBeDisabled();
});

test("4 seats and 2 standing: the refusal says why", async ({ page, request }) => {
  const api = new Api(request), event = await newEvent(api, "why", 2, 10, 10);
  await openEvent(page, event, "erin");
  for (const s of ["A1", "A2", "A3", "A4"]) await seat(page, s).click();
  await page.getByTestId("with-standing").selectOption("2");
  await page.getByTestId("hold-seats").click();
  const text = await page.getByTestId("refusal").textContent();
  console.log(`  a buyer with no tickets who asks for 6 reads: "${text}"`);
  expect(text, "tells a buyer who has 0 that the most is 4, or that 6 is too many").not.toBe("You have 0 of 4 tickets for this event");
});

test("paid tickets stay on My tickets after 50 later checkouts that came to nothing", async ({ page, request }) => {
  const api = new Api(request), event = await newEvent(api, "history", 2, 10, 100), buyer = `hist-${Date.now().toString(36)}`;
  const hold = () => api.post(`/api/events/${event}/holds`, { buyer, standing: 1 });
  const paid = (await hold()).order.id;
  await api.post(`/api/orders/${paid}/pay`, { buyer });
  for (let i = 0; i < 50; i++) await api.post(`/api/orders/${(await hold()).order.id}/release`, { buyer });
  await page.goto("/#/tickets");
  await become(page, buyer);
  await expect(page.getByTestId("tickets")).toContainText(buyer);
  await expect(page.locator(`[data-order-id="${paid}"]`)).toBeVisible({ timeout: 5000 });
});

test("keyboard only: pick, hold, pay", async ({ page, request }) => {
  const api = new Api(request), event = await newEvent(api, "keys", 3, 10);
  await openEvent(page, event, "alice");
  await seat(page, "A1").focus();
  await page.keyboard.press("ArrowRight");
  await page.keyboard.press("ArrowDown");
  await expect(seat(page, "B2")).toBeFocused();
  await page.keyboard.press("Space");
  await expect(seat(page, "B2")).toHaveAttribute("aria-pressed", "true");
  await page.waitForResponse((r) => r.url().includes(`/api/events/${event}?`)); // a poll must not move the focus
  await expect(seat(page, "B2")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.getByTestId("hold-seats")).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("checkout-seats")).toHaveText("B2");
  for (let i = 0; i < 40 && !(await page.getByTestId("pay").evaluate((el) => el === document.activeElement)); i++) await page.keyboard.press("Tab");
  await expect(page.getByTestId("pay")).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("ticket-seat").first()).toHaveText("B2");
});

test("dark theme: remembered, and text keeps its contrast", async ({ page, request }) => {
  const api = new Api(request), event = await newEvent(api, "dark", 3, 10, 5);
  await api.post(`/api/events/${event}/holds`, { buyer: "bob", seats: ["A1"] });
  const sold = (await api.post(`/api/events/${event}/holds`, { buyer: "bob", seats: ["A2"] })).order.id;
  await api.post(`/api/orders/${sold}/pay`, { buyer: "bob" });
  const low: string[] = [];
  for (const theme of ["light", "dark"]) {
    await page.goto(`/#/event?id=${event}`);
    await become(page, "alice");
    if ((await page.locator("html").getAttribute("data-theme") ?? "light") !== theme) await page.getByTestId("theme-toggle").click();
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
    await expect(seat(page, "A1")).toHaveAttribute("data-state", "held");
    for (const id of ["seat-A1", "seat-A2", "seat-A3", "selection", "hold-seats", "hold-best", "standing-left", "your-count", "system-health"]) {
      const ratio = await page.getByTestId(id).evaluate((el) => {
        const ctx = document.createElement("canvas").getContext("2d", { willReadFrequently: true })!;
        const chain: Element[] = [];
        for (let n: Element | null = el; n; n = n.parentElement) chain.unshift(n);
        ctx.fillStyle = "#fff"; ctx.fillRect(0, 0, 1, 1);
        for (const n of chain) { ctx.fillStyle = getComputedStyle(n).backgroundColor; ctx.fillRect(0, 0, 1, 1); }
        const lum = () => { const [r, g, b] = [...ctx.getImageData(0, 0, 1, 1).data].map((v) => v / 255).map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
        const back = lum(); ctx.fillStyle = getComputedStyle(el).color; ctx.fillRect(0, 0, 1, 1); const text = lum();
        return (Math.max(back, text) + 0.05) / (Math.min(back, text) + 0.05);
      });
      if (ratio < 4.5) low.push(`${theme} ${id} ${ratio.toFixed(2)}`);
    }
    await page.screenshot({ path: `${test.info().outputDir}/${theme}.png`, fullPage: true });
  }
  console.log(`  below 4.5:1: ${low.join(", ") || "none"}`);
  expect(low).toEqual([]);
});
