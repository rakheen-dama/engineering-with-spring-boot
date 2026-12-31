import type { Page } from "@playwright/test";
import { expect, test } from "../support/fixtures";
import { away, destinationOf, typed } from "../support/geo";
import { ridePage } from "../support/people";
import { within } from "../support/wait";

// Independent QA: every screen and state at a phone's size and on a desktop, light and dark, and the keyboard alone. Pictures to look at.
//   QA_RUN=<folder> npx playwright test -c exploratory/playwright.config.ts qa-look

const SIZES = { phone: { width: 390, height: 844 }, desktop: { width: 1440, height: 900 } };
async function look(page: Page, name: string, themes: ("light" | "dark")[] = ["light", "dark"], sizes: (keyof typeof SIZES)[] = ["phone", "desktop"]) {
  const before = page.viewportSize()!;
  for (const size of sizes) {
    await page.setViewportSize(SIZES[size]);
    for (const theme of themes) {
      await page.evaluate((t) => document.documentElement.setAttribute("data-theme", t), theme);
      await page.waitForTimeout(150);
      await page.screenshot({ path: test.info().outputPath(`${name}-${size}-${theme}.png`) });
    }
    const wide = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    if (wide > 0) console.log(`      WIDER than the screen by ${wide} px: ${name}, ${size}`);
  }
  await page.setViewportSize(before);
}

test.use({ where: "J3" });

test("every screen", async ({ journey, browser }) => {
  const fresh = await browser.newContext({ baseURL: "http://localhost:31100", viewport: SIZES.phone, locale: "en-GB", timezoneId: "Europe/London" });
  const first = await fresh.newPage();
  await first.goto("/");
  await expect(first.getByTestId("be-ada")).toBeVisible();
  await look(first, "01-welcome");
  await fresh.close();

  const [ada, dee, gwen] = [await journey.rider("ada"), await journey.driver("dee"), await journey.dispatcher()];
  await look(ada.page, "02-ride-empty");
  await ada.page.getByTestId("pickup").fill("somewhere");
  await ada.page.getByTestId("pickup").blur();
  await look(ada.page, "03-ride-wrong-place", ["light"], ["phone"]);
  await look(dee.page, "04-drive-off");
  await dee.onDuty(700, 60);
  await look(dee.page, "05-drive-on");
  await ada.getPrice();
  await look(ada.page, "06-price");
  const one = await ada.request();
  await dee.isAsked(one.id, one.at + 60_000);
  await look(dee.page, "07-offer");
  await look(ada.page, "08-searching");
  await dee.app.by("accept").click();
  await ada.isMatched(one.id, one.at + 60_000);
  await look(ada.page, "09-matched");
  await look(dee.page, "10-to-the-pickup");
  await look(gwen.page, "11-dispatch");
  await dee.app.by("pick-up").click();
  await ada.sees(one.id, "PICKED_UP", Date.now() + 8000);
  await look(ada.page, "12-on-the-way");
  await dee.app.by("finish").click();
  await ada.sees(one.id, "COMPLETED", Date.now() + 8000);
  await look(ada.page, "13-arrived");
  await look(dee.page, "14-finished");
  const two = await ada.rides();
  const offer = await dee.isAsked(two.id, two.at + 60_000);
  await within(15, "it ran out", async () => (await dee.person.now()).restingUntil);
  await expect(dee.app.by("resting")).toBeVisible();
  await expect(dee.app.offer({ offer })).toBeHidden();
  await look(dee.page, "15-resting");
  await ada.sees(two.id, "NO_DRIVERS", two.at + 66_000);
  await look(ada.page, "16-nobody");
  await ada.page.reload();
  await expect(ada.page.getByTestId("pickup")).toBeVisible();
  await look(ada.page, "17-nobody-then-reload", ["light"], ["phone"]);
  await ada.app.go("/trips");
  await expect(ada.app.trip(one.id)).toBeVisible();
  await look(ada.page, "18-trips");
  await ada.app.by("behind-the-scenes").click();
  await look(ada.page, "19-behind-the-scenes");
  await ada.page.goto("/nowhere");
  await look(ada.page, "20-nowhere", ["light"]);
  await ada.page.goto("/drive");
  await look(ada.page, "21-ada-drives", ["light"], ["phone"]);
  await journey.gwen.json("POST", "/api/city/drivers", { count: 60, around: { lat: journey.area.lat, lng: journey.area.lng }, radiusMetres: 4000, silentPercent: 20 });
  await journey.gwen.json("POST", "/api/city/concert", { riders: 20, at: { lat: journey.area.lat, lng: journey.area.lng } });
  await gwen.page.waitForTimeout(6000);
  await look(gwen.page, "22-dispatch-concert");
  await gwen.page.evaluate(() => document.querySelector("[data-testid=concert]")?.scrollIntoView());
  await look(gwen.page, "23-city-buttons", ["light"]);
  await within(70, "the riders are settled", async () => (await journey.gwen.city()).concert?.settledAt, 1000);
});

/** Tab until this is what has the focus. */
async function tabTo(page: Page, id: string, most = 40) {
  for (let n = 1; n <= most; n++) {
    await page.keyboard.press("Tab");
    const now = await page.evaluate(() => {
      const e = document.activeElement as HTMLElement | null;
      const s = e && getComputedStyle(e);
      return e && s && { id: e.dataset.testid ?? "", ring: (s.outlineStyle !== "none" && s.outlineWidth !== "0px") || s.boxShadow !== "none", what: `${e.tagName} ${(e.getAttribute("aria-label") ?? e.innerText ?? "").slice(0, 40)}` };
    });
    if (now && !now.ring && n < 12) await page.screenshot({ path: test.info().outputPath(`no-ring-${n}-${now.what.replace(/\W+/g, "-").slice(0, 30)}.png`) });
    if (now && !now.ring) console.log(`      no ring on ${now.what}`);
    if (now?.id === id) return n;
  }
  throw new Error(`${id} isn't reached with ${most} tabs`);
}

test("the keyboard alone", async ({ browser, journey }) => {
  const at = `?at=${journey.area.lat},${journey.area.lng}`;
  const open = async (who: string, address: string) => {
    const context = await browser.newContext({ baseURL: "http://localhost:31100", viewport: SIZES.desktop, locale: "en-GB", timezoneId: "Europe/London" });
    context.setDefaultTimeout(15_000);
    const page = await context.newPage();
    await page.goto(address);
    await expect(page.getByTestId(`be-${who}`)).toBeVisible();
    console.log(`      ${who}: ${await tabTo(page, `be-${who}`)} tabs to the name`);
    await page.keyboard.press("Enter");
    return page;
  };
  const dee = await open("dee", `/drive${at}`);
  console.log(`      ${await tabTo(dee, "my-place")} tabs to the place`);
  await dee.keyboard.type(typed(away(journey.area, 300)));
  console.log(`      ${await tabTo(dee, "on-duty")} to On duty`);
  await dee.keyboard.press("Enter");
  await expect(dee.getByTestId("duty")).toHaveAttribute("data-state", "on");
  const ada = await open("ada", ridePage(journey.area));
  console.log(`      ${await tabTo(ada, "pickup")} tabs to the pickup`);
  await ada.keyboard.type(typed(journey.area));
  await tabTo(ada, "destination");
  await ada.keyboard.type(typed(destinationOf(journey.area)));
  await ada.keyboard.press("Enter");
  await expect(ada.getByTestId("price")).toBeVisible();
  const where = await ada.evaluate(() => (document.activeElement as HTMLElement).dataset.testid ?? document.activeElement!.tagName);
  console.log(`      after the price the focus is on ${where}; ${await tabTo(ada, "request")} tabs to the button`);
  await ada.keyboard.press("Enter");
  await expect(ada.getByTestId("countdown")).toBeVisible();
  console.log(`      after the press the focus is on ${await ada.evaluate(() => (document.activeElement as HTMLElement).dataset.testid ?? document.activeElement!.tagName)}`);
  await expect(dee.getByTestId("offer")).toBeVisible({ timeout: 20_000 });
  const shown = Date.now();
  const tabs = await tabTo(dee, "accept");
  await dee.screenshot({ path: test.info().outputPath("focus-on-accept.png") });
  await dee.keyboard.press("Enter");
  await expect(dee.getByTestId("ride")).toBeVisible();
  console.log(`      ${tabs} tabs to Accept, accepted ${Date.now() - shown} ms after the card came`);
  await tabTo(dee, "pick-up");
  await dee.keyboard.press("Space");
  await expect(dee.getByTestId("finish")).toBeVisible();
  await tabTo(dee, "finish");
  await dee.keyboard.press("Enter");
  await expect(ada.locator('[data-testid="ride"][data-status="COMPLETED"]')).toBeVisible({ timeout: 8000 });
  console.log(`      ${await tabTo(ada, "switcher")} tabs to the switcher`);
  await ada.keyboard.press("Enter");
  await ada.keyboard.press("ArrowDown");
  await ada.screenshot({ path: test.info().outputPath("switcher-by-keyboard.png") });
  await ada.keyboard.press("Enter");
  await expect(ada.getByTestId("switcher")).toHaveAttribute("data-person", "ben");
  await ada.context().close();
  await dee.context().close();
});
