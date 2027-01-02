// Pictures of every screen for the README (../docs/screens/), on a fresh system with run.sh's samples. Not a journey. It leaves two posts and a refused draft of Ben's.
//   node exploratory/screens.ts
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { chromium } from "@playwright/test";
import { CHROME } from "../support/chrome.ts";
import { BASE_URL } from "../support/env.ts";
import { type TestFile, textAsPhoto } from "../support/files.ts";
import { Halfstop, type Who } from "../support/screen.ts";
import { within } from "../support/wait.ts";
import { APP, main } from "./lib.ts";

const to = join(APP, "docs", "screens");
mkdirSync(to, { recursive: true });
const folder = mkdtempSync(join(process.env.QA_TMP ?? tmpdir(), "halfstop-screens-"));
/** Drawn by ffmpeg, so that nobody's picture is in the repository. */
function made(name: string, kind: TestFile["kind"], ...args: string[]): TestFile {
  const path = join(folder, name);
  execFileSync("ffmpeg", ["-v", "error", "-nostdin", "-y", "-f", "lavfi", "-i", ...args, path]);
  return { path, kind, bytes: 0, fingerprint: "" }; // the page looks for itself
}
const photo = made("tide.jpg", "photo", "mandelbrot=size=1500x1200:start_x=-0.10109:start_y=0.95628:start_scale=0.022:maxiter=3000:outer=normalized_iteration_count", "-frames:v", "1", "-q:v", "3");
const film = made("dusk.mp4", "video", "gradients=size=1280x720:rate=25:duration=60:nb_colors=4:c0=0x1b2a49:c1=0xc8553d:c2=0xf28f3b:c3=0xffd5c2:seed=5:speed=0.008", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p");

await main({ ana: ["ben", "cleo", "the-gallery"], ben: ["ana", "the-gallery"], cleo: ["ana", "dan"], dan: ["ben", "the-gallery"] }, async () => {
  const browser = await chromium.launch(CHROME);
  const open = async (who: Who, size: { width: number; height: number }) => {
    const app = new Halfstop(await (await browser.newContext({ baseURL: BASE_URL, viewport: size, locale: "en-GB" })).newPage());
    await app.open("/people");
    await app.actAs(who);
    return app;
  };
  const picture = (app: Halfstop, name: string) => app.page.screenshot({ path: join(to, `${name}.png`) });
  const there = (app: Halfstop) => within(15, "the pictures are there", () => app.page.evaluate(() => [...document.images].filter((i) => i.getBoundingClientRect().top < innerHeight).every((i) => i.complete && i.naturalWidth > 0)));
  const phone = { width: 412, height: 860 }, desk = { width: 1280, height: 860 };
  try {
    const ben = await open("ben", phone);
    await ben.open("/new");
    const film_ = await ben.newPost(film, "Nothing happens, slowly.");
    await film_.finished;
    await (await ben.newPost(await textAsPhoto(), "My diary")).finished;
    await ben.open("/new");
    const input = ben.by("new-file");
    await ((await input.evaluate((e) => e instanceof HTMLInputElement)) ? input : input.locator("input[type=file]")).setInputFiles(photo.path);
    await ben.by("new-caption").fill("High tide at the edge of the set.");
    await there(ben);
    await picture(ben, "new-post");
    await ben.by("new-post").click();
    await within(60, "the three drafts are where they should be", async () => {
      const is = await ben.page.locator('[data-testid^="draft-"]').evaluateAll((all) => all.map((e) => (e as HTMLElement).dataset.status));
      return ["posted", "refused", "processing"].every((s) => is.includes(s)) && (await ben.page.getByTestId("pieces").count()) > 0 && Number(await ben.page.getByTestId("pieces").first().getAttribute("data-done")) > 8;
    });
    await picture(ben, "drafts");

    const ana = await open("ana", phone);
    await ana.open("/");
    await ana.shows(Date.now() + 15_000, "Ben's photo is on top", (posts) => posts[0]?.caption.startsWith("High tide"));
    await there(ana);
    await picture(ana, "feed");

    const wide = await open("ana", desk);
    await wide.open("/people/the-gallery");
    await within(15, "the grid is there", async () => (await wide.by("grid").getByTestId(/^post-/).count()) >= 3);
    await there(wide);
    await picture(wide, "profile");
    await wide.go("/");
    await wide.shows(Date.now() + 15_000, "the feed is there", (posts) => posts.length > 3);
    await there(wide);
    await wide.by("behind-the-scenes").first().click();
    await within(10, "it says what the backend did", async () => /DynamoDB/.test(await wide.page.locator("body").innerText()));
    await picture(wide, "behind-the-scenes");
    await within(120, "the film is posted", async () => (await ben.page.locator('[data-testid^="draft-"][data-status="processing"]').count()) === 0);
  } finally {
    await browser.close();
  }
});
