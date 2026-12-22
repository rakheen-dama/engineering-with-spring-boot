// What QA found when it used the app as a person would (qa/QA.md, m3 and m6).
import type { Locator, Page } from "@playwright/test";
import { furnish, type Mock } from "../../dev/mock.ts";
import { activityIdAt } from "../../src/recorder/activityId.ts";
import { expect, test } from "./fixtures.ts";

const SCALE = /^a square is/;

/** LOOK=<folder>: pictures for eyes, light and dark, phone and desk. */
async function look(page: Page, name: string) {
  const to = process.env.LOOK;
  if (!to) return;
  for (const theme of ["light", "dark"] as const)
    for (const [size, viewport] of [["phone", { width: 390, height: 844 }], ["desk", { width: 1440, height: 900 }]] as const) {
      await page.emulateMedia({ colorScheme: theme });
      await page.setViewportSize(viewport);
      await page.waitForTimeout(400);
      await page.screenshot({ path: `${to}/${name}-${size}-${theme}.png`, fullPage: true });
    }
}

/** Ada rides due south-west, fast (32 m in 2 s): where she is now is the bottom-left corner of the sheet, and the marker goes past the line's end. */
function southWest(mock: Mock, already = 40) {
  const start = Date.now() - already * 2000;
  const activityId = activityIdAt(start);
  let n = 0;
  const step = (at: number) => {
    const [lat, lon] = [54.6 - n * 0.0002, -3.13 - n * 0.00028];
    mock.live.update("ada", { activityId, type: "RIDE", state: "RECORDING", distanceMeters: n * 32, movingSeconds: n * 2, points: { seq: [n], lat: [Math.round(lat * 1e6) / 1e6], lon: [Math.round(lon * 1e6) / 1e6], at: [at] } });
    n++;
  };
  while (n <= already) step(start + n * 2000);
  const timer = setInterval(() => step(Date.now()), 2000);
  return () => clearInterval(timer);
}

/** Pixels of the route's colour that the sheet paints under the scale label. */
async function routeUnder(page: Page, label: Locator, paint: string): Promise<number> {
  const box = (await label.boundingBox())!;
  return page.evaluate(({ box, paint }) => {
    const canvas = document.querySelector<HTMLCanvasElement>("[data-testid=way] canvas, [data-testid=route] canvas")!;
    const at = canvas.getBoundingClientRect();
    const ratio = canvas.width / at.width;
    const [r, g, b] = paint.match(/\d+/g)!.map(Number);
    const data = canvas.getContext("2d")!.getImageData((box.x - at.x) * ratio, (box.y - at.y) * ratio, box.width * ratio, box.height * ratio).data;
    let n = 0;
    for (let i = 0; i < data.length; i += 4) if (data[i + 3] > 200 && Math.abs(data[i] - r) + Math.abs(data[i + 1] - g) + Math.abs(data[i + 2] - b) < 60) n++;
    return n;
  }, { box, paint });
}

for (const [size, viewport] of [["phone", { width: 390, height: 844 }], ["desk", { width: 1440, height: 900 }]] as const)
  test(`following, ${size}: neither the marker nor the route covers the scale`, async ({ phone, mock }) => {
    const stop = southWest(mock);
    try {
      await phone.page.setViewportSize(viewport);
      const page = await phone.open("/follow/ada", "ben");
      const marker = page.getByTestId("marker");
      await expect(marker).toBeVisible();
      const label = page.getByTestId("way").getByText(SCALE);
      await expect(label).toBeVisible();
      await page.waitForTimeout(2500); // the marker moves on, and a new point is painted
      const paint = await marker.evaluate((m) => getComputedStyle(m).backgroundColor);
      expect(await routeUnder(page, label, paint), "route pixels under the scale").toBe(0);
      // Every frame for 4 s: is the marker over the label?
      const covered = await page.evaluate(() => new Promise<number>((done) => {
        const marker = document.querySelector("[data-testid=marker]")!;
        const label = [...document.querySelectorAll("[data-testid=way] span")].find((e) => e.textContent!.startsWith("a square is"))!;
        const until = performance.now() + 4000;
        let frames = 0;
        const look = () => {
          const [m, l] = [marker.getBoundingClientRect(), label.getBoundingClientRect()];
          const over = m.left < l.right && l.left < m.right && m.top < l.bottom && l.top < m.bottom;
          const top = document.elementFromPoint((Math.max(m.left, l.left) + Math.min(m.right, l.right)) / 2, (Math.max(m.top, l.top) + Math.min(m.bottom, l.bottom)) / 2);
          if (over && !label.contains(top)) frames++;
          if (performance.now() < until) requestAnimationFrame(look);
          else done(frames);
        };
        look();
      }));
      expect(covered, "frames in which the marker covers the scale").toBe(0);
      await expect(page.getByTestId("way").getByText("Start", { exact: true })).toBeVisible();
      await expect(page.getByTestId("way").getByText("Finish", { exact: true }), "she is still out").toHaveCount(0);
      if (size === "phone") await look(page, "follow");
    } finally {
      stop();
    }
  });

test("an activity: back to the feed, and the route says where it started and where it finished", async ({ phone, mock }) => {
  const { ada } = furnish(mock);
  const page = await phone.open(`/activities/ada/${ada.page.activityId}`);
  await expect(page.getByTestId("route")).toHaveAttribute("data-kind", "full");
  const route = page.getByTestId("route");
  await expect(route.getByText("Start", { exact: true })).toBeVisible();
  await expect(route.getByText("Finish", { exact: true })).toBeVisible();
  await look(page, "activity");
  await page.getByRole("link", { name: "Back to the feed" }).click();
  await expect(page).toHaveURL(/\/feed$/);
});

test("a board that leaves places out says so between them", async ({ phone, mock }) => {
  furnish(mock);
  await phone.page.route("**/api/leaderboards/**", (route) => route.fulfill({
    status: 200, contentType: "application/json",
    body: JSON.stringify({ type: "RUN", region: "world", window: "week", facts: [],
      entries: [{ rank: 1, athleteId: "cleo", metres: 9000 }, { rank: 2, athleteId: "ben", metres: 8000 }, { rank: 3, athleteId: "hana", metres: 7000 }],
      me: { rank: 56, athleteId: "ada", metres: 100 } }),
  }));
  const page = await phone.open("/boards");
  await expect(page.getByTestId("board")).toHaveAttribute("data-state", "there");
  const gap = page.getByTestId("board-gap");
  await expect(gap).toHaveText(/places 4 to 55/i);
  expect(await page.locator("[data-testid=board] li").evaluateAll((items) => items.map((i) => i.getAttribute("data-testid")))).toEqual(["board-cleo", "board-ben", "board-hana", "board-gap", "board-ada"]);
  await look(page, "board-gap");
  await page.unroute("**/api/leaderboards/**");
});

test("no network, three rides finished: each waits for signal and can be told apart; once online, one at a time is being saved", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.ready();
  await phone.context.setOffline(true);
  const ids: string[] = [];
  for (let i = 0; i < 3; i++) {
    await phone.start({ type: "RUN" });
    await phone.step(2 + i);
    await page.getByTestId("finish").click();
    await expect(phone.recorder).toHaveAttribute("data-state", "ready");
    ids.push((await page.locator("[data-testid^=on-this-phone-]").last().getAttribute("data-testid"))!.replace("on-this-phone-", ""));
  }
  const items = page.locator("[data-testid^=on-this-phone-]");
  await expect(items).toHaveCount(3);
  await page.waitForTimeout(1500); // the saver tries, one after the other
  for (const id of ids) {
    const item = page.getByTestId(`on-this-phone-${id}`);
    await expect(item).toHaveAttribute("data-status", "waiting");
    await expect(item).toContainText("On this phone, waiting for signal.");
    await expect(item).toContainText(/\d+\.\d\d km, \d+:\d\d/);
  }
  expect(new Set(await items.evaluateAll((all) => all.map((i) => i.querySelector("p")!.textContent))).size, "three lines that differ").toBe(3);
  await look(page, "waiting");
  const saving: number[] = [];
  const watch = setInterval(() => void items.evaluateAll((all) => all.filter((i) => i.getAttribute("data-status") === "saving").length).then((n) => saving.push(n), () => {}), 50);
  await phone.context.setOffline(false);
  await expect.poll(() => mock.of("ada").length).toBe(3);
  clearInterval(watch);
  expect(Math.max(...saving)).toBeLessThanOrEqual(1);
});
