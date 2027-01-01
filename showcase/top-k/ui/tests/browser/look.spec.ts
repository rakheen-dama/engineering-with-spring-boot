// Pictures of every screen and state, for eyes: both themes, a phone and a desk. LOOK=<folder> npm run test:browser -- look
import { TITLES } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

const to = process.env.LOOK;
test.skip(!to, "only when somebody wants to look");

for (const theme of ["light", "dark"] as const) {
  for (const [size, viewport] of [["390", { width: 390, height: 844 }], ["1280", { width: 1280, height: 860 }]] as const)
    test.describe(`${theme} ${size}`, () => {
      test.use({ colorScheme: theme, viewport });

      test("the board", async ({ mock, open, page, by }) => {
        const shot = async (name: string, fullPage = false) => {
          await page.waitForTimeout(400);
          await page.screenshot({ path: `${to}/${name}-${size}-${theme}.png`, fullPage });
        };
        await open("/");
        await expect(by("nobody")).toBeVisible();
        await shot("board-01-nobody");
        mock.afternoon();
        for (let i = 0; i < 4; i++) mock.lend(`qa-1-${"abcd"[i]}`, 30 - 9 * i);
        mock.incomplete = true;
        await by("tab-today").click();
        await expect(by("late-note")).toBeVisible();
        await shot("board-02-today-incomplete");
        mock.incomplete = false;
        await by("tab-last-60-minutes").click();
        await expect(by("row-qa-1-a")).toBeVisible();
        await shot("board-03-live", true);
        await by("tab-ever").click();
        await expect(by("board")).toHaveAttribute("data-window", "ever");
        await shot("board-04-ever");
        await by("row-qa-1-a").count();
        await page.locator("[data-testid^=row-] a").nth(2).click();
        await expect(by("title-window-ever")).toBeVisible();
        await shot("title-01");
        await by("title-close").click();
        await by("behind-the-scenes-toggle").click();
        await shot("behind-the-scenes");
        await by("behind-the-scenes-toggle").click();
        mock.instead = ({ path }) => (path.startsWith("/v1") ? { status: 503, code: "figures-unavailable" } : undefined);
        await expect(by("freshness")).toHaveAttribute("data-state", "offline");
        await shot("board-05-offline");
        await page.reload();
        await expect(by("no-figures")).toBeVisible();
        await shot("board-06-never-an-answer");
        mock.instead = null;
        mock.publishing = false;
        mock.behind = 700_000;
        mock.waiting = 18_249;
        mock.publish();
        await expect(by("freshness")).toHaveAttribute("data-state", "catching-up");
        await shot("board-07-catching-up");
        await expect(by("freshness")).toHaveAttribute("data-state", "stopped", { timeout: 15_000 });
        await shot("board-08-stopped");
      });

      test("the rest", async ({ mock, open, page, by }) => {
        const shot = async (name: string, fullPage = true) => {
          await page.waitForTimeout(400);
          await page.screenshot({ path: `${to}/${name}-${size}-${theme}.png`, fullPage });
        };
        mock.afternoon();
        await open("/sheets");
        await expect(page.locator("[data-testid^=sheet-day-]").first()).toBeVisible();
        await shot("sheets-01-list");
        const of = (kind: string, status: string) => [...mock.sheets.values()].find((s) => s.head.kind === kind && s.head.status === status)!.head;
        for (const [n, s] of [of("day", "open"), of("day", "final"), of("month", "incomplete")].entries()) {
          await page.goto(`${mock.origin}/sheets/${s.kind}/${s.id}`);
          await expect(by("sheet")).toBeVisible();
          await shot(`sheets-0${n + 2}-${s.status}`, false);
        }
        await page.goto(`${mock.origin}/sheets/day/2020-01-01`);
        await expect(by("sheet-gone")).toBeVisible();
        await shot("sheets-05-gone", false);
        await page.goto(`${mock.origin}/counting`);
        await expect(by("partition-3")).toBeVisible();
        await shot("counting-01");
        mock.counting.setAside = [{ partition: 1, firstOffset: 4410, lastOffset: 4419, deskId: "desk-13", loans: 10, reason: "refused-by-database", at: new Date(Date.now() - 1e8).toISOString() }];
        mock.counting.gaps = [{ partition: 3, reason: "records-expired", fromOffset: 900, toOffset: null, loanedFrom: new Date(Date.now() - 3e9).toISOString(), loanedTo: new Date(Date.now() - 2e9).toISOString(), noticedAt: new Date(Date.now() - 1e9).toISOString() }];
        await expect(by("gaps")).toHaveAttribute("data-count", "1");
        await shot("counting-02-trouble");
        await page.goto(`${mock.origin}/desks`);
        await expect(by("lend-start")).toBeVisible();
        await shot("desks-01");
        await by("lend-start").click();
        await by("van-away").click();
        await by("line-cut").click();
        await expect(by("requests-waiting")).not.toHaveAttribute("data-count", "0");
        mock.comparing.end = { toHandIn: 180, windows: [{ window: "ever", titlesCompared: 600, titlesNotListed: 0, handedIn: 326_886, counted: 326_886, differ: 0, differing: [] }, { window: "today", titlesCompared: 600, titlesNotListed: 0, handedIn: 9120, counted: 9119, differ: 1, differing: [{ titleId: TITLES[6].titleId, handedIn: 31, counted: 30 }] }, { window: "this-month", titlesCompared: 598, titlesNotListed: 2, handedIn: 47_990, counted: 47_990, differ: 0, differing: [] }] };
        await by("compare").click();
        await expect(by("comparison")).toHaveAttribute("data-status", "done");
        await shot("desks-02-busy");
        mock.instead = ({ path }) => (path.startsWith("/api/demo") ? { status: 502, code: "upstream-unavailable" } : undefined);
        await expect(by("desks-offline")).toBeVisible();
        await shot("desks-03-offline", false);
      });
    });

  for (const [size, viewport] of [["1920x1080", { width: 1920, height: 1080 }], ["1080x1920", { width: 1080, height: 1920 }], ["390x844", { width: 390, height: 844 }]] as const)
    test(`the wall ${size} ${theme}`, async ({ mock, open, page, by }) => {
      mock.afternoon();
      await page.emulateMedia({ colorScheme: theme });
      await page.setViewportSize(viewport);
      await open("/?wall=1&window=today");
      await expect(by("board")).toBeVisible();
      await page.waitForTimeout(400);
      await page.screenshot({ path: `${to}/wall-${size}-${theme}.png` });
      await page.mouse.move(200, 200);
      await page.waitForTimeout(300);
      await page.screenshot({ path: `${to}/wall-awake-${size}-${theme}.png` });
    });
}
