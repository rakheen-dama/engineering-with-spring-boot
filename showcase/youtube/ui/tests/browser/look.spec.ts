// Pictures of every screen, for eyes: both themes, and a phone. LOOK=<folder> npx playwright test -c tests/playwright.config.ts look
import { furnish } from "../../dev/mock.ts";
import { expect, open, test } from "./fixtures.ts";

const to = process.env.LOOK;
test.skip(!to, "only when somebody wants to look");

for (const theme of ["light", "dark"] as const)
  for (const [size, viewport] of [["wide", { width: 1280, height: 860 }], ["phone", { width: 390, height: 780 }]] as const)
    test(`${theme} ${size}`, async ({ mock, page }) => {
      await page.emulateMedia({ colorScheme: theme, reducedMotion: "reduce" });
      await page.setViewportSize(viewport);
      const shot = (name: string, fullPage = true) => page.screenshot({ path: `${to}/${name}-${size}-${theme}.png`, fullPage });
      const { long } = furnish(mock);
      await page.goto(mock.origins.app);
      await expect(page.getByTestId("be-ines")).toBeVisible();
      await shot("0-welcome");
      await page.getByTestId("be-ines").click();
      await expect(page.getByTestId(`pick-up-${long.id}`)).toBeVisible();
      await page.waitForLoadState("networkidle");
      await shot("1-shelf");
      const cdp = await page.context().newCDPSession(page);
      await cdp.send("Network.enable");
      const speed = (mbit: number) => cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: (mbit * 1e6) / 8, uploadThroughput: -1 });
      await speed(2);
      await open(page, long, "pick-up");
      await page.waitForTimeout(9000);
      await speed(30);
      await page.waitForTimeout(9000);
      await shot("2-watch");
      mock.position("ines", long, 31, 900);
      await expect(page.getByTestId("carried-on")).toBeVisible({ timeout: 9000 });
      await page.getByTestId("behind-the-scenes-toggle").click();
      await page.waitForTimeout(300);
      await shot("3-watch-elsewhere", false);
      await page.getByTestId("behind-the-scenes-toggle").click();

      await page.getByTestId("switcher").click();
      await page.waitForTimeout(200);
      await shot("4-switcher", false);
      await page.getByTestId("person-mara").click();
      await page.getByRole("link", { name: "My bench" }).click();
      await page.waitForLoadState("networkidle");
      await shot("5-bench");
      await page.getByRole("link", { name: "Upload", exact: true }).click();
      mock.atTheDoor = ({ part }) => (part > 5 ? "late" : undefined);
      await page.getByTestId("upload-file").setInputFiles({ name: "Handle pulling, take 3.mov", mimeType: "video/quicktime", buffer: Buffer.alloc(40_000_000, 7) });
      await page.getByTestId("upload-title").fill("Pulling a handle that fits a hand");
      await page.getByTestId("upload-summary").fill("How wet the clay should be, and when to stop pulling");
      await page.getByTestId("upload-start").click();
      await expect(page.getByTestId("part-5")).toHaveAttribute("data-state", "sent");
      await shot("6-upload");
      mock.pieceMs = 500;
      mock.nextMedia = "noise";
      const c = mock.clip("mara", "Trimming the foot of a bowl", { summary: "Centring it upside down without breaking the rim", status: "uploaded", media: "noise", sizeBytes: 61_300_000 });
      page.on("dialog", (d) => d.accept());
      await page.goto(`${mock.origins.app}/bench/${c.id}`);
      await expect.poll(() => c.run?.pieces?.done ?? 0).toBeGreaterThan(7);
      mock.down.processing = true;
      await page.waitForTimeout(400);
      mock.down.processing = false;
      await expect.poll(() => c.run?.pieces?.done ?? 0).toBeGreaterThan(13);
      mock.down.storage = true;
      await expect(page.getByTestId("storage-away")).toBeVisible();
      await shot("7-own-clip");
      mock.down.storage = false;
    });
