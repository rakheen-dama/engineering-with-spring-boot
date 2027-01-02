// Pictures of every screen and state, for eyes: both themes, a phone and a desk. LOOK=<folder> npm run test:browser -- look
import { readFileSync } from "node:fs";
import path from "node:path";
import { furnish } from "../../dev/mock.ts";
import { MEDIA } from "../../dev/media.ts";
import { bytes, expect, MIB, test } from "./fixtures.ts";

const to = process.env.LOOK;
test.skip(!to, "only when somebody wants to look");
const photo = { name: "harbour.jpg", mimeType: "image/jpeg", buffer: to ? readFileSync(path.join(MEDIA, "harbour", "source.jpg")) : Buffer.alloc(0) };

for (const theme of ["light", "dark"] as const)
  for (const [size, viewport] of [["390", { width: 390, height: 844 }], ["1280", { width: 1280, height: 860 }]] as const)
    test.describe(`${theme} ${size}`, () => {
      test.use({ colorScheme: theme, viewport });
      const shoot = (page: import("@playwright/test").Page) => async (name: string, fullPage = false) => {
        await page.waitForTimeout(350);
        await page.screenshot({ path: `${to}/${name}-${size}-${theme}.png`, fullPage });
      };

      test("the feed", async ({ meet, mock }) => {
        furnish(mock);
        const ana = await meet("/", "ana");
        const shot = shoot(ana.page);
        await expect(ana.by("picture").first()).toHaveAttribute("data-there", "true");
        await shot("feed-01-top");
        mock.post("ben", "New", "moon");
        mock.post("ben", "New", "moon");
        await expect(ana.by("new-posts")).toBeVisible();
        await shot("feed-02-new-posts");
        await ana.page.evaluate(() => document.querySelectorAll("video")[0].closest("article")!.scrollIntoView({ block: "center" }));
        await expect(ana.by("video").first()).toHaveAttribute("data-playing", "true");
        await shot("feed-03-video");
        await ana.by("behind-the-scenes-toggle").click();
        await shot("feed-04-behind-the-scenes");
        await ana.by("behind-the-scenes-toggle").click();
        await ana.page.evaluate(() => document.querySelectorAll("article")[2].scrollIntoView());
        await shot("feed-05-tall");
        mock.down.follow = true;
        await ana.page.reload();
        await expect(ana.by("feed-partial")).toBeVisible();
        await shot("feed-06-partial");
        mock.down.follow = false;
        mock.down.edge = true;
        const dan = await meet("/", "dan", { colorScheme: theme, viewport });
        await expect(dan.by("feed-empty")).toBeVisible();
        await shoot(dan.page)("feed-07-empty");
        const cleo = await meet("/", "cleo", { colorScheme: theme, viewport });
        await expect(cleo.by("picture").first()).toBeAttached();
        await shoot(cleo.page)("feed-08-no-edge");
        mock.down.post = true;
        await cleo.page.reload();
        await expect(cleo.by("not-answering")).toBeVisible();
        await shoot(cleo.page)("feed-09-not-answering");
      });

      test("people", async ({ meet, mock }) => {
        furnish(mock);
        const nobody = await meet("/", null);
        await expect(nobody.by("be-ana")).toBeVisible();
        await shoot(nobody.page)("welcome");
        const ana = await meet("/people", "ana");
        const shot = shoot(ana.page);
        await expect(ana.by("person-ben")).toBeVisible();
        await shot("people-01");
        await ana.open("/people/ben");
        await expect(ana.by("posts-count")).toHaveText(/\d/);
        await shot("profile-01");
        mock.down.follow = true;
        await ana.page.reload();
        await expect(ana.by("followers")).toHaveText("Not available right now");
        await shot("profile-02-no-counts");
        await ana.open("/people");
        await expect(ana.by("people-away")).toBeVisible();
        await shot("people-02-away");
        await ana.open("/posts/01a2d5ac-3c16-7b1e-9f02-5d8c1a7e4f31");
        await expect(ana.by("not-here")).toBeVisible();
        await shot("post-02-not-here");
      });

      test("posting", async ({ meet, mock }) => {
        furnish(mock);
        mock.stepMs = 3000;
        const ben = await meet("/new", "ben");
        const shot = shoot(ben.page);
        await expect(ben.by("limits")).toHaveText(/8 MB/);
        await shot("new-01");
        await ben.by("new-file").setInputFiles(photo);
        await ben.by("new-caption").fill("First light on the harbour, from the end of the long pier");
        await shot("new-02-chosen", true);
        await ben.by("new-file").setInputFiles({ name: "big.jpg", mimeType: "image/jpeg", buffer: bytes(9 * MIB) });
        await shot("new-03-too-large", true);
        let hold = true;
        mock.standstill = ({ part }) => (part > 2 && hold ? new Promise((r) => { const t = setInterval(() => !hold && (clearInterval(t), r()), 50); }) : undefined);
        await ben.post({ name: "a.mp4", mimeType: "video/mp4", buffer: bytes(38 * MIB) }, "Market day");
        await expect(ben.page.locator("[data-testid^=part-][data-state=sent]")).toHaveCount(2, { timeout: 15_000 });
        await shot("drafts-01-uploading", true);
        hold = false;
        await expect(ben.by("pieces")).toBeVisible({ timeout: 40_000 });
        await ben.page.waitForTimeout(2500);
        await shot("drafts-02-pieces", true);
        mock.down.processing = true;
        await expect(ben.page.getByText("as soon as processing is back")).toBeVisible();
        await shot("drafts-03-processing-away", true);
        mock.down.processing = false;
        mock.stepMs = 100;
        await expect(ben.by("see-post")).toBeVisible({ timeout: 20_000 });
        await ben.page.locator("[data-status=uploading]").getByTestId("go-on").setInputFiles({ name: "b.mp4", mimeType: "video/mp4", buffer: bytes(1000) });
        await expect(ben.by("not-the-same-file")).toBeVisible();
        await shot("drafts-04-not-the-same", true);
        await ben.by("see-post").click();
        await expect(ben.by("video")).toHaveAttribute("data-playing", "true");
        await ben.by("behind-the-scenes-toggle").click();
        await expect(ben.by("fact-copied")).toBeVisible();
        await shot("post-01");
      });
    });
