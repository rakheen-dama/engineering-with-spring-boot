import { expect, test } from "./fixtures.ts";
import type { Mock } from "../../dev/mock.ts";

test.use({ viewport: { width: 1280, height: 860 } });
const sheet = (mock: Mock, kind: string, status: string) => [...mock.sheets.values()].find((s) => s.head.kind === kind && s.head.status === status)!;

test("a sheet: its status in words, what came in later, and the file", async ({ mock, open, page, by }) => {
  await open("/sheets");
  await expect(page.locator("[data-testid^=sheet-hour-]")).toHaveCount(24);
  await expect(page.locator("[data-testid^=sheet-day-]")).toHaveCount(8);
  await expect(page.locator("[data-testid^=sheet-month-]")).toHaveCount(2);
  const { head, loans } = sheet(mock, "day", "open");
  await by(`sheet-day-${head.id}`).click();
  await expect(page).toHaveURL(new RegExp(`/sheets/day/${head.id}$`));
  const open_ = by("sheet");
  for (const [name, value] of [["kind", "day"], ["id", head.id], ["status", "open"], ["loans", head.loans], ["later", head.cameInLater]]) await expect(open_).toHaveAttribute(`data-${name}`, String(value));
  await expect(by("sheet-status")).toHaveText(/^open until \d+ [A-Z][a-z]+$/);
  // A late loan arrives while the sheet is open.
  loans.set("qa-a", 9000);
  Object.assign(head, { loans: head.loans + 40, cameInLater: head.cameInLater + 40, revision: head.revision + 1 });
  await expect(open_).toHaveAttribute("data-later", String(head.cameInLater));
  await expect(by("sheet-row-qa-a")).toHaveAttribute("data-rank", "1");
  await expect(by(`sheet-day-${head.id}`)).toHaveAttribute("data-loans", String(head.loans));
  await expect(page.locator("[data-testid^=sheet-row-]")).toHaveCount(100);
  await by("sheet-all").click();
  await expect.poll(() => page.locator("[data-testid^=sheet-row-]").count()).toBeGreaterThan(400);
  const [file] = await Promise.all([page.waitForEvent("download"), by("sheet-csv").click()]);
  expect(file.suggestedFilename()).toBe(`dueslip-day-${head.id}-open.csv`);
  await by(`sheet-day-${sheet(mock, "day", "final").head.id}`).click();
  await expect(by("sheet-status")).toHaveText("final");
  await by(`sheet-month-${sheet(mock, "month", "incomplete").head.id}`).click();
  await expect(by("sheet-status")).toHaveText("incomplete");
  await expect(open_).toContainText("Some loans are missing");
});

test("sheets: offline keeps them, an unknown one is said to be unknown", async ({ mock, open, page, by }) => {
  const { head } = sheet(mock, "day", "open");
  await open(`/sheets/day/${head.id}`);
  await expect(by("sheet")).toBeVisible();
  mock.instead = ({ path }) => (path.startsWith("/v1") ? { status: 503, code: "figures-unavailable" } : undefined);
  await expect(by("freshness")).toHaveAttribute("data-state", "offline");
  await expect(by("sheet")).toHaveAttribute("data-loans", String(head.loans));
  await expect(page.locator("[data-testid^=sheet-row-]")).toHaveCount(100);
  mock.instead = null;
  await page.goto(`${mock.origin}/sheets/day/2020-01-01`);
  await expect(by("sheet-gone")).toBeVisible();
});

test("the counting room", async ({ mock, open, by }) => {
  mock.counting.repeats = { requests: 17, lastMinute: 3 };
  await open("/counting");
  await expect(by("partition-2")).toHaveAttribute("data-waiting", "10");
  await expect(by("partition-2")).toHaveAttribute("data-counted-up-to", /Z$/);
  await expect(by("repeats")).toHaveAttribute("data-count", "17");
  await expect(by("set-aside")).toHaveAttribute("data-count", "0");
  await expect(by("gaps")).toHaveAttribute("data-count", "0");
  mock.counting.setAside = [{ partition: 1, firstOffset: 1, lastOffset: 2, deskId: null, loans: 2, reason: "unreadable", at: new Date().toISOString() }];
  await expect(by("set-aside")).toHaveAttribute("data-count", "1");
  await expect(by("set-aside")).toContainText("couldn’t be read");
});

test("what is switched off isn't there", async ({ mock, open, page, by }) => {
  mock.meta = { demo: false, countingRoom: false };
  await open("/counting");
  await expect(by("nowhere")).toBeVisible();
  await expect(by("nav-counting")).toHaveCount(0);
  await expect(by("nav-desks")).toHaveCount(0);
  await page.goto(`${mock.origin}/desks`);
  await expect(by("nowhere")).toBeVisible();
  expect(mock.of("GET", /demo|counting/)).toEqual([]);
});

test("the desks: every button does what it says", async ({ mock, open, by }) => {
  await open("/desks");
  await expect(by("not-dueslip")).toHaveText("This is not Dueslip. It plays the libraries.");
  await by("lend-rate").fill("2001");
  await expect(by("lend-start")).toBeDisabled();
  await by("lend-rate").fill("120");
  await by("lend-start").click();
  await expect(by("desks-now")).toHaveText("The desks are lending 120 books a second.");
  await by("van-away").click();
  await by("lose-count").fill("3");
  await by("lose-answers").click();
  await by("line-cut").click();
  await expect(by("requests-waiting")).not.toHaveAttribute("data-count", "0");
  expect(mock.desks.van.outOfReach).toBe(true);
  await by("line-reconnect").click();
  await by("van-back").click();
  await expect(by("requests-waiting")).toHaveAttribute("data-count", "0");
  await by("lend-stop").click();
  await expect(by("desks-now")).toHaveText("Nobody is lending.");
  await expect(by("lend-rate")).toHaveValue("120");
  expect(mock.calls.filter((c) => c.method !== "GET").map((c) => [c.method, c.path, c.body])).toEqual([
    ["PUT", "/api/demo/lending", { loansPerSecond: 120 }], ["PUT", "/api/demo/van", { outOfReach: true }], ["POST", "/api/demo/lost-answers", { count: 3 }], ["PUT", "/api/demo/line", { cut: true }],
    ["PUT", "/api/demo/line", { cut: false }], ["PUT", "/api/demo/van", { outOfReach: false }], ["PUT", "/api/demo/lending", { loansPerSecond: 0 }],
  ]);
});

test("the books are compared, title by title", async ({ mock, open, by }) => {
  mock.desks.loans.toHandIn = 180;
  mock.desks.van = { outOfReach: true, loansOnBoard: 180 };
  await open("/desks");
  await by("compare").click();
  await expect(by("comparison")).toHaveAttribute("data-status", "running");
  await expect(by("comparison")).toHaveAttribute("data-status", "done");
  await expect(by("comparison")).toHaveAttribute("data-id", "1");
  await expect(by("comparison-ever")).toContainText("Desks handed in 278,673. Board counted 278,673. 0 titles differ.");
  for (const [name, value] of [["compared", 600], ["not-listed", 0], ["handed-in", 278_673], ["counted", 278_673], ["differ", 0]]) await expect(by("comparison-ever")).toHaveAttribute(`data-${name}`, String(value));
  await expect(by("comparison")).toContainText("180 more loans are still to be handed in.");
  mock.comparing.end = { status: "failed", reason: "unsettled", windows: [], countedUpTo: null };
  await by("compare").click();
  await expect(by("comparison")).toHaveAttribute("data-status", "failed");
  await expect(by("comparison")).toContainText("Some requests still have no answer");
});

test("a lost answer: what may be repeated is, what may not isn't", async ({ mock, open, by }) => {
  await open("/desks");
  await expect(by("lend-start")).toBeVisible();
  let lost = 0;
  mock.instead = ({ method }) => (method !== "GET" && lost++ < 1 ? "lost" : undefined);
  await by("lend-start").click();
  await expect(by("desks-now")).toHaveText("The desks are lending 200 books a second.");
  expect(mock.of("PUT", "/api/demo/lending")).toHaveLength(2);
  lost = 0;
  await by("lose-answers").click();
  await expect(by("desks-problem")).toContainText("may have been done");
  expect(mock.of("POST", "/api/demo/lost-answers")).toHaveLength(1);
});

test("the desks away: said on their own screen, with how things stood", async ({ mock, open, page, by }) => {
  await open("/desks");
  await expect(by("lend-start")).toBeVisible();
  mock.instead = ({ path }) => (path.startsWith("/api/demo") ? { status: 502, code: "upstream-unavailable" } : undefined);
  await expect(by("desks-offline")).toContainText("The desks aren’t answering.");
  await expect(by("requests-waiting")).toBeVisible();
  await page.goto(mock.origin);
  await expect(by("freshness")).toHaveAttribute("data-state", "live");
});
