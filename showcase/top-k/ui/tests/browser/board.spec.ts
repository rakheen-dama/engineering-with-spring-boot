import type { Page } from "@playwright/test";
import { TITLES, type Mock } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

test.use({ viewport: { width: 1280, height: 860 } });

const HOUR = "last-60-minutes";
const order = (page: Page) => page.evaluate(() => [...document.querySelectorAll<HTMLElement>(".rows > li")]
  .map((r) => ({ id: r.dataset.title!, x: parseFloat(r.style.translate), y: parseFloat(r.style.translate.split(" ")[1] ?? "0") })).sort((a, b) => a.x - b.x || a.y - b.y).map((r) => r.id));
const three = (mock: Mock) => ["qa-a", "qa-b", "qa-c"].forEach((id, i) => mock.lend(id, 30 - i * 10));
/** By hand, so that a test knows which publication the page has. */
const publish = async (mock: Mock, page: Page) => {
  mock.publish();
  await expect(page.getByTestId("board")).toHaveAttribute("data-revision", String(mock.revision));
};

test("the board, as the contract names its parts", async ({ mock, open, page, by }) => {
  mock.afternoon();
  mock.lend("qa-a", 500);
  mock.publishing = false;
  mock.publish();
  await open("/");
  await expect(by("board")).toBeVisible();
  const board = by("board");
  await expect(board).toHaveAttribute("data-window", HOUR);
  await expect(board).toHaveAttribute("data-loans", "1800");
  await expect(board).toHaveAttribute("data-start", /T.*:00\.000Z$/);
  await expect(board).toHaveAttribute("data-counted-up-to", /Z$/);
  await expect(by("row-qa-a")).toHaveAttribute("data-rank", "1");
  await expect(by("row-qa-a")).toHaveAttribute("data-loans", "500");
  await expect(by("row-qa-a")).toContainText("not in the catalogue");
  await expect(by("since")).toHaveText(/^since \d\d:\d\d/);
  await expect(by("freshness")).toHaveText(/^Every loan handed in up to \d+ seconds? ago is counted$/);
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(100);
  await expect(by("late-note")).toHaveCount(0);
  for (const w of ["today", "this-month", "ever"]) {
    await by(`tab-${w}`).click();
    await expect(board).toHaveAttribute("data-window", w);
    await expect(by(`tab-${w}`)).toHaveAttribute("aria-selected", "true");
    await expect(page).toHaveURL(new RegExp(`window=${w}`));
  }
  await expect(board).toHaveAttribute("data-start", "");
  await page.goBack();
  await expect(board).toHaveAttribute("data-window", "this-month");
});

test("times are the network's, whatever the browser's zone is", async ({ mock, browser }) => {
  const page = await (await browser.newContext({ timezoneId: "Asia/Tokyo" })).newPage();
  await page.goto(mock.origin);
  const london = new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/London", hour: "2-digit", minute: "2-digit" });
  const start = await page.getByTestId("board").getAttribute("data-start");
  await expect(page.getByTestId("since")).toContainText(london.format(new Date(start!)));
  await page.context().close();
});

test("a row is the same element as it moves, and a number goes straight to the next", async ({ mock, open, page, by }) => {
  three(mock);
  mock.publishing = false;
  mock.publish();
  await open("/");
  await expect(by("board")).toBeVisible();
  expect(await order(page)).toEqual(["qa-a", "qa-b", "qa-c"]);
  const row = await by("row-qa-c").elementHandle();
  await page.evaluate(() => {
    const seen: string[] = ((window as any).numbers = []);
    new MutationObserver(() => seen.push(document.querySelector("[data-testid=row-qa-c] .loans")!.textContent!)).observe(document.querySelector(".rows")!, { subtree: true, childList: true, characterData: true, attributes: true });
  });
  mock.loans[HOUR].set("qa-c", 45);
  await publish(mock, page);
  expect(await order(page)).toEqual(["qa-c", "qa-a", "qa-b"]);
  expect(await page.evaluate((was) => was === document.querySelector("[data-testid=row-qa-c]"), row)).toBe(true);
  expect(new Set(await page.evaluate(() => (window as any).numbers as string[]))).toEqual(new Set(["45 loans"]));
});

test("a moved row glides; with less motion it doesn't", async ({ mock, open, page }) => {
  three(mock);
  mock.publishing = false;
  mock.publish();
  await page.addInitScript(() => {
    const seen: unknown[] = ((window as any).animated = []);
    const animate = Element.prototype.animate;
    Element.prototype.animate = function (frames, options) {
      seen.push([(this as HTMLElement).dataset.title ?? "tint", (options as KeyframeAnimationOptions).duration]);
      return animate.call(this, frames, options);
    };
  });
  await open("/");
  await expect(page.getByTestId("board")).toBeVisible();
  mock.loans[HOUR].set("qa-c", 25);
  await publish(mock, page);
  const animated = () => page.evaluate(() => (window as any).animated.splice(0) as unknown[]);
  expect((await animated()).sort()).toEqual([["qa-b", 250], ["qa-c", 250], ["tint", 900]]);
  await page.emulateMedia({ reducedMotion: "reduce" });
  mock.loans[HOUR].set("qa-c", 45);
  await publish(mock, page);
  expect(await order(page)).toEqual(["qa-c", "qa-a", "qa-b"]);
  expect(await animated()).toEqual([]);
});

test("under the pointer rows hold their places and the figures go on; let go, they sort", async ({ mock, open, page, by }) => {
  three(mock);
  mock.publishing = false;
  mock.publish();
  await open("/");
  await expect(by("board")).toBeVisible();
  await by("row-qa-b").hover();
  mock.loans[HOUR].set("qa-c", 45);
  mock.loans[HOUR].delete("qa-b");
  mock.loans[HOUR].set("qa-new", 50);
  await publish(mock, page);
  expect(await order(page)).toEqual(["qa-a", "qa-b", "qa-c"]);
  await expect(by("row-qa-c")).toHaveAttribute("data-loans", "45");
  await expect(by("row-qa-c")).toHaveAttribute("data-rank", "2");
  await expect(by("row-qa-b")).toHaveAttribute("data-loans", "");
  await expect(by("row-qa-b")).toContainText("off the list");
  await page.mouse.move(5, 5);
  await expect.poll(() => order(page)).toEqual(["qa-new", "qa-c", "qa-a"]);
});

test("the keyboard's focus holds the rows too, a click's doesn't", async ({ mock, open, page, by }) => {
  three(mock);
  mock.publishing = false;
  mock.publish();
  await open("/");
  await expect(by("board")).toBeVisible();
  await by("tab-last-60-minutes").focus();
  await page.keyboard.press("Tab"); // the way to have it read out
  await page.keyboard.press("Tab");
  await expect(by("row-qa-a").getByRole("link")).toBeFocused();
  mock.loans[HOUR].set("qa-c", 45);
  await publish(mock, page);
  expect(await order(page)).toEqual(["qa-a", "qa-b", "qa-c"]);
  await expect(by("row-qa-a").getByRole("link")).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(by("title-panel")).toHaveAttribute("data-title", "qa-a");
  await page.keyboard.press("Escape");
  await expect(by("title-panel")).toHaveCount(0);
  await expect(by("row-qa-a").getByRole("link")).toBeFocused();
  await page.keyboard.press("Shift+Tab");
  await expect.poll(() => order(page)).toEqual(["qa-c", "qa-a", "qa-b"]);
  await by("row-qa-b").click();
  await by("title-close").click();
  await page.mouse.move(5, 5);
  mock.loans[HOUR].set("qa-b", 60);
  await publish(mock, page);
  await expect.poll(() => order(page)).toEqual(["qa-b", "qa-c", "qa-a"]);
});

test("offline keeps the last figures with their time, never an empty board, and ends by itself", async ({ mock, open, page, by }) => {
  mock.afternoon();
  await open("/");
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(100);
  mock.instead = () => ({ status: 502, code: "upstream-unavailable" });
  await expect(by("freshness")).toHaveAttribute("data-state", "offline");
  await expect(by("freshness")).toHaveText(/^Can't reach the board\. Figures from \d\d:\d\d:\d\d$/);
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(100);
  await expect(page.locator(".rows")).toHaveClass(/dimmed/);
  mock.instead = () => "lost";
  await page.waitForTimeout(2500);
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(100);
  mock.instead = null;
  await expect(by("freshness")).toHaveAttribute("data-state", "live");
  await expect(page.locator(".rows")).not.toHaveClass(/dimmed/);
});

test("nobody answers at all: offline after 5 s", async ({ mock, open, by }) => {
  await open("/");
  await expect(by("freshness")).toHaveAttribute("data-state", "live");
  mock.instead = () => "silence";
  await expect(by("freshness")).toHaveAttribute("data-state", "offline", { timeout: 8000 });
});

test("a page that never had an answer shows no figures", async ({ mock, open, page, by }) => {
  mock.instead = () => ({ status: 503, code: "figures-unavailable" });
  await open("/");
  await expect(by("freshness")).toHaveText("Can't reach the board.");
  await expect(by("board")).toHaveCount(0);
  await expect(by("since")).toHaveCount(0);
  expect(await page.locator("main").innerText()).not.toMatch(/\d+ loan/);
  mock.instead = null;
  await expect(by("freshness")).toHaveAttribute("data-state", "live");
});

test("a window that doesn't answer: the old one stays chosen until then, and its figures never stand under the new name", async ({ mock, open, by }) => {
  mock.afternoon();
  await open("/");
  await expect(by("board")).toBeVisible();
  let let_go = () => {};
  const wait = new Promise<void>((r) => (let_go = r));
  mock.hold = ({ path }) => (path.endsWith("/ever") ? wait : undefined);
  await by("tab-ever").click();
  await expect(by("tab-ever")).toHaveAttribute("aria-busy", "true");
  await expect(by(`tab-${HOUR}`)).toHaveAttribute("aria-selected", "true");
  await expect(by("board")).toHaveAttribute("data-window", HOUR);
  let_go();
  await expect(by("board")).toHaveAttribute("data-window", "ever");
  mock.hold = null;
  mock.instead = ({ path }) => (path.endsWith("/today") ? { status: 502, code: "upstream-unavailable" } : undefined);
  await by("tab-today").click();
  await expect(by("no-figures")).toBeVisible();
  await expect(by("freshness")).toHaveText("Can't reach the board.");
  await by("tab-ever").click();
  await expect(by("board")).toHaveAttribute("data-window", "ever");
});

test("an older revision is never shown", async ({ mock, open, page, by }) => {
  three(mock);
  mock.publishing = false;
  mock.publish();
  await open("/");
  await expect(by("board")).toBeVisible();
  const shown = String(mock.revision);
  await expect(by("board")).toHaveAttribute("data-revision", shown);
  mock.revision -= 10;
  mock.loans[HOUR].set("qa-c", 99);
  mock.publish();
  await expect(by("freshness")).toHaveAttribute("data-state", "offline");
  await expect(by("row-qa-c")).toHaveAttribute("data-loans", "10");
  await expect(by("board")).toHaveAttribute("data-revision", shown);
  mock.revision += 20;
  await publish(mock, page);
  await expect(by("row-qa-c")).toHaveAttribute("data-loans", "99");
});

test("catching up and stopped, with their words; incomplete says so", async ({ mock, open, by }) => {
  mock.publishing = false;
  mock.behind = 60_000;
  mock.waiting = 18_249;
  mock.incomplete = true;
  mock.publish();
  await open("/?window=today");
  await expect(by("freshness")).toHaveText(/^Counted up to \d\d:\d\d:\d\d( on .*)?; about 18,200 loans waiting$/);
  await expect(by("incomplete")).toHaveText("Some loans are missing from these figures.");
  await expect(by("late-note")).toHaveText("Vans and desks without signal can hand in loans up to 7 days later.");
  await expect(by("freshness")).toHaveAttribute("data-state", "stopped", { timeout: 15_000 });
  await expect(by("freshness")).toHaveText(/^Counting has stopped\. Figures as of \d\d:\d\d:\d\d( on .*)?$/);
});

test("a title: its place in the four windows and on the last sheets", async ({ mock, open, page, by }) => {
  mock.afternoon();
  mock.lend("qa-a", 70);
  mock.publish();
  await open("/");
  await by("row-qa-a").click();
  await expect(page).toHaveURL(/title=qa-a/);
  await expect(by("title-panel")).toHaveAttribute("data-title", "qa-a");
  await expect(by(`title-window-${HOUR}`)).toHaveAttribute("data-loans", "70");
  await expect(page.locator("[data-testid^=title-day-]")).toHaveCount(7);
  await expect(page.locator("[data-testid^=title-day-]").first()).toHaveAttribute("data-loans", "0");
  await expect(page.locator("[data-testid^=title-day-]").first()).toHaveAttribute("data-rank", "");
  for (let i = 0; i < 1000; i++) mock.loans.ever.set(`many-${i}`, 5000);
  await expect(by("title-window-ever")).toContainText("not among the first 1,000");
  await expect(by("title-window-ever")).toHaveAttribute("data-loans", "");
  await page.goBack();
  await expect(by("title-panel")).toHaveCount(0);
  await page.goto(`${mock.origin}/?title=${encodeURIComponent("no such/title")}`);
  await expect(by("title-impossible")).toBeVisible();
  expect(mock.of("GET", /such/)).toEqual([]);
  await page.goto(`${mock.origin}/?title=a:b.c`);
  await expect(by(`title-window-${HOUR}`)).toContainText("0 loans");
});

test("on a phone a title covers the board", async ({ mock, open, page, by }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  mock.afternoon();
  await open("/");
  await page.locator("[data-testid^=row-]").first().click();
  await expect(by("title-window-ever")).toBeVisible();
  expect(await by("title-panel").evaluate((d) => d.matches(":modal") && d.getBoundingClientRect().width === innerWidth)).toBe(true);
  await page.keyboard.press("Escape");
  await expect(by("title-panel")).toHaveCount(0);
});

test("a hidden tab stops asking, and asks at once when it is seen again", async ({ mock, open, page, by }) => {
  await open("/");
  await expect(by("board")).toBeVisible();
  const hide = (hidden: boolean) => page.evaluate((h) => {
    Object.defineProperty(document, "hidden", { configurable: true, value: h });
    document.dispatchEvent(new Event("visibilitychange"));
  }, hidden);
  await hide(true);
  await page.waitForTimeout(300);
  const before = mock.of("GET", /board/).length;
  await page.waitForTimeout(4500);
  expect(mock.of("GET", /board/).length).toBe(before);
  await hide(false);
  await expect.poll(() => mock.of("GET", /board/).length, { timeout: 1000 }).toBe(before + 1);
});

test("the wall changes its window every 15 s, stays when nobody answers, and can be left", async ({ mock, open, page, by }) => {
  test.setTimeout(90_000);
  mock.afternoon();
  await page.setViewportSize({ width: 1920, height: 1080 });
  await page.clock.install();
  await open("/?wall=1");
  await expect(by("board")).toHaveAttribute("data-window", HOUR);
  expect(await page.evaluate(() => document.documentElement.scrollHeight <= innerHeight)).toBe(true);
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(20);
  await expect(by("behind-the-scenes")).toBeAttached();
  await page.clock.runFor(15_100);
  await expect(by("board")).toHaveAttribute("data-window", "today");
  mock.instead = () => "lost";
  await page.clock.runFor(15_100);
  await expect(by("freshness")).toHaveAttribute("data-state", "offline");
  await expect(by("board")).toHaveAttribute("data-window", "today");
  await expect(page.locator("[data-testid^=row-]")).toHaveCount(20);
  await page.mouse.move(100, 100);
  await by("wall-pause").click();
  await by("wall-leave").click();
  await expect(by("nav-board")).toBeVisible();
});

test("behind the scenes: the facts, and the last 20 calls with their traces", async ({ mock, open, by }) => {
  mock.afternoon();
  mock.facts = [{ key: "held", text: "Counted up to 14:03:07 because a transaction on partition 2 is still open" }];
  await open("/");
  await by("behind-the-scenes-toggle").click();
  await expect(by("fact-merged")).toHaveText("Merged from 4 shards: 3 + 1 + 4 + 2 of the first 10 titles");
  await expect(by("fact-held")).toBeVisible();
  await expect(by("request-log-row").first()).toContainText("/v1/board/last-60-minutes");
  await expect(by("trace-link").first()).toHaveAttribute("href", /^http:\/\/localhost:31130\/trace\/[0-9a-f]{32}$/);
  await expect.poll(() => by("request-log-row").count(), { timeout: 8000 }).toBeGreaterThan(3);
  await by("nav-sheets").click();
  await expect(by("facts")).toHaveCount(0);
});

test("the board is read out on request, and says nothing by itself", async ({ mock, open, page, by }) => {
  mock.lend(TITLES[0].titleId, 3);
  mock.lend("qa-a", 1);
  mock.publish();
  await open("/");
  await by("read-out").focus();
  await page.keyboard.press("Enter");
  await expect(page.getByText(`Most lent in the last 60 minutes: 1, ${TITLES[0].title}, 3 loans; 2, qa-a, 1 loan.`)).toBeAttached();
});

for (const width of [320, 390, 768, 1024, 1280, 2560])
  test(`nothing is wider than a window of ${width}`, async ({ mock, open, page, by }) => {
    mock.afternoon();
    await page.setViewportSize({ width, height: 900 });
    for (const address of ["/?window=ever", "/sheets", "/counting", "/desks"]) {
      await open(address);
      await expect(address === "/desks" ? by("lend-start") : by("freshness")).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth), address).toBe(0);
    }
  });
