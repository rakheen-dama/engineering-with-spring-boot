// What a reviewer found in the finished page: each of these failed on the build of 31 December, 17:20.
import type { Page } from "@playwright/test";
import { TITLES, type Mock } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

test.use({ viewport: { width: 1280, height: 860 } });

const HOUR = "last-60-minutes";
const day = (mock: Mock, n = 0) => [...mock.sheets.values()].filter((s) => s.head.kind === "day")[n].head;
const hide = (page: Page, hidden: boolean) => page.evaluate((h) => {
  Object.defineProperty(document, "hidden", { configurable: true, value: h });
  document.dispatchEvent(new Event("visibilitychange"));
}, hidden);
const failing = (what: RegExp) => ({ path }: { path: string }) => (what.test(path) ? { status: 502, code: "upstream-unavailable" } : undefined);

// 1
for (const [name, address, line, figures] of [
  ["the board", "/", "freshness", ".rows"],
  ["a title", "/?title=hw-0001", "title-freshness", "[data-testid=title-window-ever]"],
  ["the sheets", "/sheets", "freshness", "[data-testid^=sheet-day-]"],
  ["the counting room", "/counting", "freshness", "[data-testid=partition-0]"],
] as const)
  test(`1: shown again while nobody answers, ${name} isn't live`, async ({ mock, open, page, by }) => {
    mock.afternoon();
    await open(address);
    await expect(by(line)).toHaveAttribute("data-state", "live");
    await expect(page.locator(figures).first()).toBeVisible();
    await hide(page, true);
    mock.instead = () => "silence";
    await page.waitForTimeout(2500);
    await hide(page, false);
    await page.waitForTimeout(500);
    await expect(by(line)).toHaveAttribute("data-state", "offline", { timeout: 100 });
    await expect(by(line)).toHaveText(/^Figures from \d\d:\d\d:\d\d$/);
    expect(await page.locator(figures).first().evaluate((e) => e.closest(".dimmed") !== null)).toBe(true);
    await expect(by(line).locator("..")).not.toContainText("live");
    mock.instead = null;
    await expect(by(line)).toHaveAttribute("data-state", "live");
    expect(await page.locator(figures).first().evaluate((e) => e.closest(".dimmed") !== null)).toBe(false);
  });

// 2
test("2: buttons of different things don't block each other", async ({ mock, open, by }) => {
  await open("/desks");
  await expect(by("lend-start")).toBeVisible();
  let answer = () => {};
  const held = new Promise<void>((r) => (answer = r));
  mock.hold = ({ path }) => (path.endsWith("/lost-answers") ? held : undefined);
  await by("lose-answers").click();
  await by("lend-start").click();
  await by("van-away").click();
  await expect.poll(() => mock.desks.lending.loansPerSecond, { timeout: 2000 }).toBe(200);
  await expect.poll(() => mock.desks.van.outOfReach, { timeout: 2000 }).toBe(true);
  await expect(by("lose-answers")).toBeDisabled();
  await expect(by("desks-now")).toHaveText("The desks are lending 200 books a second.");
  answer(); // it was made before lending began: it doesn't take the page back
  await expect(by("lose-answers")).toBeEnabled();
  await expect(by("desks-now")).toHaveText("The desks are lending 200 books a second.");
  expect(mock.of("POST", "/api/demo/lost-answers")).toHaveLength(1);
});

test("2: start hangs, stop is sent at once, says so, and wins even if start is done last", async ({ mock, open, by }) => {
  await open("/desks");
  await expect(by("lend-start")).toBeVisible();
  let startIsDone = () => {};
  const late = new Promise<void>((r) => (startIsDone = r));
  mock.before = ({ method, body }) => (method === "PUT" && (body as { loansPerSecond: number }).loansPerSecond === 200 ? late : undefined);
  await by("lend-start").click();
  await expect(by("lend-start")).toHaveAttribute("aria-busy", "true");
  await expect(by("lend-stop")).toBeEnabled();
  await by("lend-stop").click();
  await expect(by("lend-stop")).toHaveAttribute("aria-busy", "true");
  await expect.poll(() => mock.of("PUT", "/api/demo/lending").map((c) => c.body), { timeout: 2000 }).toEqual([{ loansPerSecond: 200 }, { loansPerSecond: 0 }]);
  startIsDone();
  await expect(by("lend-stop")).not.toHaveAttribute("aria-busy", "true");
  await expect.poll(() => mock.desks.lending.loansPerSecond).toBe(0);
  await expect(by("desks-now")).toHaveText("Nobody is lending.");
  await expect(by("desks-problem")).toHaveCount(0);
});

// 3
test("3: the board's last figures are still there after another screen", async ({ mock, open, page, by }) => {
  mock.afternoon();
  await open("/");
  await expect(by("row-hw-0001")).toBeVisible();
  mock.instead = failing(/^\/v1/);
  await expect(by("freshness")).toHaveAttribute("data-state", "offline");
  await by("nav-sheets").click();
  await expect(by("board")).toHaveCount(0);
  await by("nav-board").click();
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(100);
  await expect(by("freshness")).toHaveText(/^Can't reach the board\. Figures from \d\d:\d\d:\d\d$/);
  await expect(by("no-figures")).toHaveCount(0);
});

test("3: an older revision isn't live after another screen either, on the board or on a sheet", async ({ mock, open, page, by }) => {
  mock.publishing = false;
  mock.lend(TITLES[0].titleId, 3);
  mock.publish();
  const { id } = day(mock);
  await open("/");
  const shown = String(mock.revision);
  await expect(by("board")).toHaveAttribute("data-revision", shown);
  await by("nav-sheets").click();
  await by(`sheet-day-${id}`).click();
  const loans = String(day(mock).loans);
  await expect(by("sheet")).toHaveAttribute("data-loans", loans);
  await by("nav-board").click();
  await expect(by("board")).toBeVisible();
  await by("nav-sheets").click();
  mock.revision -= 10;
  Object.assign(day(mock), { revision: day(mock).revision - 1, loans: 1 });
  mock.lend(TITLES[0].titleId, 50);
  mock.publish();
  await by("nav-board").click();
  await expect(by("freshness")).toHaveText(/^Can't reach the board\. Figures from/);
  await expect(by("board")).toHaveAttribute("data-revision", shown);
  await expect(by(`row-${TITLES[0].titleId}`)).toHaveAttribute("data-loans", "3");
  await page.goBack();
  await by(`sheet-day-${id}`).click();
  await expect(by("sheet-freshness")).toHaveAttribute("data-state", "offline");
  await expect(by("sheet")).toHaveAttribute("data-loans", loans);
});

// 4
test("4: a sheet stays when the rest of its titles can't be had, dimmed, with its own line", async ({ mock, open, page, by }) => {
  const { id, loans } = day(mock);
  await open(`/sheets/day/${id}`);
  await expect(page.locator("[data-testid^=sheet-row-]")).toHaveCount(100);
  await expect(by("sheet-freshness")).toBeHidden();
  mock.instead = failing(/^\/v1\/sheets\//);
  await by("sheet-all").click();
  await expect(by("sheet-freshness")).toHaveAttribute("data-state", "offline");
  await expect(by("sheet-freshness")).toBeVisible();
  await expect(by("freshness")).toHaveAttribute("data-state", "live");
  await expect(by("sheet")).toHaveAttribute("data-loans", String(loans));
  await expect(page.locator("[data-testid^=sheet-row-]")).toHaveCount(100);
  for (const part of [page.locator("[data-testid^=sheet-row-]").first(), by("sheet-status")]) expect(await part.evaluate((e) => e.closest(".dimmed") !== null)).toBe(true);
  mock.instead = null;
  await expect.poll(() => page.locator("[data-testid^=sheet-row-]").count()).toBeGreaterThan(400);
  await expect(by("sheet-all")).toHaveCount(0);
  await expect(by("sheet-freshness")).toBeHidden();
});

// 5
test("5: once the desks answer again, nothing says that they don't", async ({ mock, open, page, by }) => {
  await open("/desks");
  await expect(by("lend-start")).toBeVisible();
  mock.instead = failing(/^\/api\/demo/);
  await by("lend-start").click();
  await expect(by("desks-offline")).toBeVisible();
  await expect(by("lend-start")).not.toHaveAttribute("aria-busy", "true");
  mock.instead = null;
  await expect(by("desks-offline")).toHaveCount(0);
  await expect(page.locator("main")).not.toContainText("aren’t answering");
  await expect(by("desks-now")).toHaveText("Nobody is lending.");
  await expect(by("desks-problem")).toContainText("No answer came to “Start lending”");
  await by("lend-start").click();
  await expect(by("desks-now")).toHaveText("The desks are lending 200 books a second.");
  await expect(by("desks-problem")).toHaveCount(0);
});

// 6
test("6: from one title to the next, the panel never has the one's name and the other's figures", async ({ mock, open, by }) => {
  mock.lend("qa-a", 70);
  mock.lend("qa-b", 20);
  mock.publish();
  await open("/?title=qa-a");
  const hour = by(`title-window-${HOUR}`);
  await expect(hour).toHaveAttribute("data-loans", "70");
  let answer = () => {};
  const held = new Promise<void>((r) => (answer = r));
  mock.hold = ({ path }) => (path.endsWith("/qa-b") ? held : undefined);
  await by("row-qa-b").click();
  await expect(by("title-panel")).toHaveAttribute("data-title", "qa-b");
  await expect(hour).toHaveCount(0, { timeout: 100 });
  answer();
  await expect(hour).toHaveAttribute("data-loans", "20");
  await expect(by("title-panel")).toHaveAttribute("data-title", "qa-b");
});

// 7
for (const drawer of [false, true])
  for (const [name, viewport] of [["a desk", { width: 1280, height: 860 }], ["a phone", { width: 390, height: 844 }]] as const)
    test(`7: what has the keyboard's focus is never behind a bar, on ${name}${drawer ? ", behind the scenes open" : ""}`, async ({ mock, open, page, by }) => {
      await page.setViewportSize(viewport);
      mock.afternoon();
      await open("/");
      await expect(by("row-hw-0001")).toBeVisible();
      if (drawer) await by("behind-the-scenes-toggle").click();
      await by("tab-last-60-minutes").focus();
      const hidden: string[] = [];
      const look = async (way: string) => {
        const at = await page.evaluate(() => {
          const a = document.activeElement!;
          const { top, bottom } = a.getBoundingClientRect();
          if (!a.closest(".rows")) return null;
          return { top, bottom, from: document.querySelector("header")!.getBoundingClientRect().bottom, to: document.querySelector("[data-testid=behind-the-scenes]")!.getBoundingClientRect().top, name: a.textContent };
        });
        if (at && (at.top < at.from || at.bottom > at.to)) hidden.push(`${way} ${at.name}: ${at.top}-${at.bottom} of ${at.from}-${at.to}`);
      };
      for (let i = 0; i < 42; i++) {
        await page.keyboard.press("Tab");
        await look("down");
      }
      for (let i = 0; i < 40; i++) {
        await page.keyboard.press("Shift+Tab");
        await look("up");
      }
      expect(hidden).toEqual([]);
    });
