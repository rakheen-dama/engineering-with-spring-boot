// Pictures of every screen, for eyes: both themes, a phone and a desk. LOOK=<folder> npm run test:browser -- look
import { furnish, out } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

const to = process.env.LOOK;
test.skip(!to, "only when somebody wants to look");

for (const theme of ["light", "dark"] as const)
  for (const [size, viewport] of [["desk", { width: 1280, height: 860 }], ["phone", { width: 390, height: 780 }]] as const)
    test(`${theme} ${size}`, async ({ mock, phone }) => {
      const { page } = phone;
      await page.emulateMedia({ colorScheme: theme });
      await page.setViewportSize(viewport);
      const shot = (name: string, fullPage = false) => page.screenshot({ path: `${to}/${name}-${size}-${theme}.png`, fullPage });
      const { ada, old } = furnish(mock);
      const stop = out(mock, "emil", "RIDE", 150);
      await page.goto(mock.origin);
      await expect(page.getByTestId("be-ada")).toBeVisible();
      await shot("0-welcome");
      await page.getByTestId("be-ada").click();
      await expect(page.getByTestId("start")).toBeVisible();
      await shot("1-ready");
      await page.getByTestId("simulate").check();
      await phone.start({ share: true });
      await page.evaluate(() => {
        const real = Date.now;
        let ahead = 0;
        Date.now = () => real() + (ahead += 60);
      });
      await page.waitForTimeout(4000);
      await shot("2-out");
      await page.getByTestId("pause").click();
      mock.down.live = true;
      await expect(page.getByTestId("friends-cant-see-you")).toBeVisible();
      await shot("3-paused");
      mock.down.live = false;
      let n = 0;
      mock.instead = ({ method, path }) => (method === "PUT" && path.includes("/activities/") ? (n++ ? { status: 503, code: "busy" } : { status: 400, code: "invalid-request", more: { errors: [{ field: "states[0].at", message: "is more than 10 minutes ahead" }] } }) : undefined);
      await page.getByTestId("finish").click();
      await expect(page.getByTestId("refusal")).toBeVisible();
      await phone.start();
      await page.waitForTimeout(500);
      await page.getByTestId("finish").click();
      await expect(page.getByText("waiting for signal")).toBeVisible();
      await shot("4-on-this-phone", true);
      mock.instead = null;
      await page.goto(`${mock.origin}/feed`);
      await expect(page.getByTestId("out-emil")).toBeVisible();
      await expect(page.locator("[data-testid^=activity-]").first()).toBeVisible();
      await shot("5-feed");
      await page.getByTestId("out-emil").click();
      await expect(page.getByTestId("marker")).toBeVisible();
      await page.waitForTimeout(2500);
      await shot("6-follow");
      await page.goto(`${mock.origin}/activities/ada/${ada.page.activityId}`);
      await expect(page.getByTestId("route")).toHaveAttribute("data-kind", "full");
      await page.getByTestId("behind-the-scenes-toggle").click();
      await shot("7-activity-behind");
      await page.getByTestId("behind-the-scenes-toggle").click();
      await shot("7-activity");
      await page.getByTestId("delete").click();
      await page.waitForTimeout(300);
      await shot("8-delete");
      await page.getByTestId("keep").click();
      mock.down.storage = true;
      await page.goto(`${mock.origin}/activities/ada/${old.page.activityId}`);
      await expect(page.getByTestId("route-unavailable")).toBeVisible();
      await shot("9-outline");
      await page.goto(`${mock.origin}/boards`);
      await expect(page.getByTestId("board")).toHaveAttribute("data-state", "there");
      await page.getByTestId("board-type-RUN").click();
      await page.waitForTimeout(300);
      await shot("10-boards");
      await page.goto(`${mock.origin}/friends`);
      await expect(page.getByTestId("friend-goran")).toBeVisible();
      await expect(page.getByTestId("send-out-emil")).toBeVisible();
      await shot("11-friends", true);
      stop();
    });
