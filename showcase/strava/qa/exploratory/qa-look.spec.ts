import { expect, test } from "../support/fixtures";

// Independent QA: every screen on a phone's size and a desktop's, light and dark, and with the keyboard only. Pictures go to the report's
// artifacts; what the keyboard reached is printed. Not a journey: it looks, a person judges.

const SCREENS = ["/", "/feed", "/boards", "/friends"] as const;

test("every screen, phone and desktop, light and dark", async ({ journey, browser }) => {
  const phone = await journey.device("ada");
  const id = await phone.start({ type: "RIDE", share: true });
  const stop = phone.rider.keepRiding();
  await phone.rider.ride(12).catch(() => {});
  for (const scheme of ["light", "dark"] as const) {
    for (const [kind, size] of [["phone", { width: 390, height: 844 }], ["desktop", { width: 1440, height: 900 }]] as const) {
      const context = await browser.newContext({ baseURL: "http://localhost:31100", viewport: size, colorScheme: scheme, locale: "en-GB", timezoneId: "Europe/London" });
      const page = await context.newPage();
      await page.goto("/");
      await page.getByTestId("be-ben").click();
      for (const at of [...SCREENS, "/follow/ada", `/activities/ada/${id}`]) {
        if (at.startsWith("/activities")) continue;
        await page.goto(at);
        await page.waitForTimeout(at.startsWith("/follow") ? 14_000 : 2500);
        await page.screenshot({ path: test.info().outputPath(`${scheme}-${kind}-${at.replace(/\W+/g, "_") || "record"}.png`), fullPage: true });
        const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
        if (overflow > 0) console.log(`  ${scheme} ${kind} ${at}: wider than the screen by ${overflow} px`);
      }
      await context.close();
    }
  }
  await stop();
  await phone.press("finish");
  await journey.saved(phone, id, Date.now() + 15_000);
  for (const scheme of ["light", "dark"] as const) {
    const context = await browser.newContext({ baseURL: "http://localhost:31100", viewport: { width: 390, height: 844 }, colorScheme: scheme });
    const page = await context.newPage();
    await page.goto("/");
    await page.getByTestId("be-ben").click();
    await page.goto(`/activities/ada/${id}`);
    await expect(page.getByTestId("route")).toHaveAttribute("data-kind", "full", { timeout: 10_000 });
    await page.screenshot({ path: test.info().outputPath(`${scheme}-phone-activity.png`), fullPage: true });
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.screenshot({ path: test.info().outputPath(`${scheme}-desktop-activity.png`), fullPage: true });
    await context.close();
  }
});

test("the keyboard only", async ({ browser }) => {
  const context = await browser.newContext({ baseURL: "http://localhost:31100", viewport: { width: 1280, height: 900 }, permissions: ["geolocation"], geolocation: { latitude: 54.6, longitude: -3.13 } });
  const page = await context.newPage();
  await page.goto("/");
  const walk = async (label: string, n = 40) => {
    const seen: string[] = [];
    let invisible = 0;
    for (let i = 0; i < n; i++) {
      await page.keyboard.press("Tab");
      const f = await page.evaluate(() => {
        const e = document.activeElement as HTMLElement | null;
        if (!e || e === document.body) return null;
        const s = getComputedStyle(e);
        const ring = s.outlineStyle !== "none" && s.outlineWidth !== "0px" || s.boxShadow !== "none";
        return { what: `${e.tagName.toLowerCase()}${e.dataset.testid ? `#${e.dataset.testid}` : ""} "${(e.innerText || e.getAttribute("aria-label") || "").trim().slice(0, 24)}"`, ring };
      });
      if (!f) continue;
      if (!f.ring) invisible++;
      if (seen.includes(f.what)) break;
      seen.push(f.what);
    }
    console.log(`  ${label}: ${seen.length} stops, ${invisible} without a visible focus: ${seen.join(" → ")}`);
    await page.screenshot({ path: test.info().outputPath(`keyboard-${label}.png`) });
  };
  await walk("first visit");
  // Choose who one is with the keyboard: Tab to "be-ada" and Enter.
  await page.getByTestId("be-ada").focus();
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("switcher")).toContainText("Ada");
  for (const at of ["/", "/feed", "/boards", "/friends"]) {
    await page.goto(at);
    await page.waitForTimeout(1500);
    await walk(at === "/" ? "record" : at.slice(1));
  }
  // Start and finish a ride with the keyboard alone.
  await page.goto("/");
  await page.getByTestId("simulate").focus().catch(() => {});
  await page.getByTestId("start").focus();
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("recorder")).toHaveAttribute("data-state", "RECORDING");
  await page.waitForTimeout(6000);
  await page.getByTestId("finish").focus();
  await page.keyboard.press(" ");
  await page.waitForTimeout(1500);
  console.log(`  after Space on finish: ${await page.getByTestId("recorder").getAttribute("data-state")}`);
  await page.screenshot({ path: test.info().outputPath("keyboard-finished.png") });
  await context.close();
});
