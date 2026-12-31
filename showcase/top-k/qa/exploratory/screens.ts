// Pictures of every screen for the README (../docs/screens/), on the running app. Not a check, and not a journey.
//   node exploratory/screens.ts
// On a fresh system, or the titles of journeys are in the pictures. The desks lend for a while, one of the pictures needs counting to stop, and the books are compared at the end.
import { mkdirSync } from "node:fs";
import { chromium, type Page } from "@playwright/test";
import { board, desks, json, sheets } from "../support/api.ts";
import { BASE_URL } from "../support/env.ts";
import { start, stop } from "../support/infra.ts";
import { within } from "../support/wait.ts";
import { APP, main } from "./lib.ts";

const folder = `${APP}/docs/screens/`;
mkdirSync(folder, { recursive: true });

await main(async () => {
  const browser = await chromium.launch();
  try {
    const open = async (path: string, size = { width: 1280, height: 900 }): Promise<Page> => {
      const page = await browser.newPage({ baseURL: BASE_URL, viewport: size, locale: "en-GB" });
      await page.goto(path);
      return page;
    };
    const picture = (page: Page, name: string) => page.screenshot({ path: `${folder}${name}.png`, animations: "disabled" });
    const says = (page: Page, state: string) => page.locator(`[data-testid=freshness][data-state=${state}]`).waitFor({ timeout: 40_000 });

    await desks.lend(300);
    await within(60, "a board worth a picture", async () => (await board("last-60-minutes", 100)).titles.length === 100, 1000);
    const [day] = (await sheets()).sheets.filter((s) => s.kind === "day" && s.loans > 0);
    const [first] = (await board("last-60-minutes", 1)).titles;
    const now = await open("/");
    for (const [path, name, there] of [["/", "board", `row-${first.titleId}`], [`/?title=${first.titleId}`, "title", "title-window-ever"], [`/sheets/day/${day.id}`, "sheet", "sheet-status"], ["/counting", "counting", "partition-3"], ["/?wall=1", "wall", "board"]]) {
      const page = await open(path, name === "wall" ? { width: 1600, height: 900 } : undefined);
      await page.getByTestId(there).first().waitFor();
      await says(page, "live");
      await picture(page, name);
      if (name === "board") {
        await page.getByTestId("behind-the-scenes").getByRole("button").first().click();
        await page.waitForTimeout(4500); // two more answers, so that there are calls to see
        await picture(page, "behind-the-scenes");
      }
      await page.close();
    }
    const phone = await open("/", { width: 390, height: 844 });
    await says(phone, "live");
    await picture(phone, "phone");

    await stop("loan-counter");
    await says(now, "stopped");
    await picture(now, "stopped");
    await start("loan-counter");
    await says(now, "live");

    await json("/api/demo/comparison", "POST");
    await within(130, "the books are compared", async () => (await desks.now()).comparison?.status === "done", 500);
    const room = await open("/desks", { width: 1280, height: 1100 });
    await room.getByTestId("comparison").waitFor();
    await room.getByTestId("comparison").scrollIntoViewIfNeeded();
    await picture(room, "desks");
  } finally {
    await browser.close();
  }
}, { services: ["loan-counter"], putBack: () => desks.lend(0) });
