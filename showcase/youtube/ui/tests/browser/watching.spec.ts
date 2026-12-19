import { expect, open, reports, test } from "./fixtures.ts";

const body = (c: { body: { viewing: number; order: number; position: number } }) => c.body;

test("a clip opened from the shelf plays to its end, and the trail has every second of it", async ({ mock, as, page }) => {
  const clip = mock.clip("mara", "Bars", { media: "bars" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  await expect.poll(async () => (await video.now()).ended, { timeout: 25_000 }).toBe(true);
  const trail = await video.trail();
  expect(trail[0].from).toBeLessThan(0.3);
  expect(trail.at(-1)!.to).toBeGreaterThan(11.8);
  for (let i = 1; i < trail.length; i++) expect(trail[i].from - trail[i - 1].to).toBeLessThan(0.3);
  // Every stretch is a quality that was really fetched for that piece.
  for (const s of trail) expect(mock.watched.some((w) => w.file === `${s.quality}/0000${Math.floor((s.from + s.to) / 2 / 4)}.m4s`), JSON.stringify(s)).toBe(true);
  expect(mock.watched.some((w) => w.file.startsWith("sound/"))).toBe(true);
  expect(mock.calls.filter((c) => c.path.endsWith("/viewings"))).toHaveLength(1);
  await expect.poll(() => reports(mock).at(-1)?.body.position).toBeCloseTo(12, 1);
  expect(reports(mock).map((c) => body(c).order)).toEqual(reports(mock).map((_, i) => i + 1));
  // Seen to the end, there is nothing to pick up.
  await page.getByRole("link", { name: "Shelf", exact: true }).click();
  await expect(page.getByTestId(`clip-${clip.id}`)).toBeVisible();
  await expect(page.getByTestId(`pick-up-${clip.id}`)).toHaveCount(0);
});

test("on a slow network the picture gets coarser and the trail shows it", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Network.enable");
  const limit = (mbit: number) => cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: (mbit * 1e6) / 8, uploadThroughput: -1 });
  await limit(20);
  await open(page, clip);
  await expect.poll(async () => (await video.trail()).some((s) => s.quality === "720p"), { timeout: 15_000 }).toBe(true);
  await limit(1.2);
  await expect.poll(async () => (await video.trail()).some((s, i, all) => s.quality === "240p" && all.slice(0, i).some((b) => b.quality === "720p")), { timeout: 45_000 }).toBe(true);
  // What the trail says now is the size of the picture on the screen.
  const { width } = await video.now();
  expect(width).toBe(426);
  await expect(page.getByTestId("quality-choice")).toContainText("Automatic(240p)");
});

test("a fixed quality stays, and automatic takes over again", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  await page.getByRole("radio", { name: "240p" }).check({ force: true });
  await expect.poll(async () => (await video.now()).width, { timeout: 15_000 }).toBe(426);
  const since = mock.watched.length;
  await video.jump(30);
  await video.runs();
  const pieces = mock.watched.slice(since).map((w) => w.file).filter((f) => /^\d+p\/\d/.test(f));
  expect(pieces.length).toBeGreaterThan(0);
  expect(pieces.filter((f) => !f.startsWith("240p/"))).toEqual([]);
  await page.getByRole("radio", { name: /Automatic/ }).check({ force: true });
  await expect.poll(async () => (await video.now()).width, { timeout: 15_000 }).toBeGreaterThan(426);
});

test("an upright clip has no bars, and one without sound says so", async ({ mock, as, page }) => {
  const clip = mock.clip("mara", "Upright", { media: "upright" });
  const silent = mock.clip("mara", "Silent", { media: "silent" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  const [box, now] = [(await video.element.boundingBox())!, await video.now()];
  expect(now.height).toBeGreaterThan(now.width);
  expect(Math.abs(box.width / box.height - 720 / 1280)).toBeLessThan(0.01);
  await page.goBack();
  await open(page, silent);
  await video.runs();
  await expect(page.getByRole("button", { name: "this clip has no sound" })).toBeDisabled();
  await expect(page.getByRole("radio")).toHaveCount(3); // automatic and two: a small source has no 720p
});

test("carries on on another device, and the first one is told", async ({ mock, as, page, browser }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const one = await as("ines");
  await open(page, clip);
  await one.runs();
  await one.jump(15);
  await one.reaches(16);
  await page.getByTestId("play-pause").click();
  const stopped = (await one.now()).time;
  await expect.poll(() => reports(mock).at(-1)?.body.position).toBeCloseTo(stopped, 1);

  const context = await browser.newContext({ viewport: { width: 1280, height: 860 } });
  const there = await context.newPage();
  const two = await as("ines", "/", there);
  await expect(there.getByTestId(`pick-up-${clip.id}`)).toContainText("Pick up at 0:16");
  const before = reports(mock).length;
  await open(there, clip, "pick-up");
  await expect(there.getByTestId("picked-up")).toContainText("Picked up at 0:16");
  await two.reaches(stopped);
  expect((await two.now()).time).toBeLessThan(stopped + 5);
  expect(reports(mock).length, "opening it, and being put there, reports nothing").toBe(before);
  await two.jump(30);
  await expect.poll(() => reports(mock).at(-1)?.body.position).toBeGreaterThanOrEqual(30);

  await expect(page.getByTestId("carried-on")).toHaveCount(0);
  await one.element.click();
  await expect(page.getByTestId("carried-on")).toContainText("You carried on on another device", { timeout: 8000 });
  expect((await one.now()).paused).toBe(true);
  await there.getByTestId("play-pause").click();
  const ours = reports(mock).filter((c) => body(c).viewing === body(reports(mock)[0]).viewing).length;
  await one.element.click(); // plays, but no longer reports
  await page.waitForTimeout(5500);
  expect(reports(mock).filter((c) => body(c).viewing === body(reports(mock)[0]).viewing)).toHaveLength(ours);

  const latest = reports(mock).at(-1)!.body.position;
  const promised = await page.getByTestId("go-on-here").innerText();
  await page.getByTestId("go-on-here").click();
  await expect(page.getByTestId("carried-on")).toHaveCount(0);
  // Where the other one is by now, which may be a little further than it was when the button was drawn.
  await expect.poll(async () => Math.abs((await one.now()).time - latest)).toBeLessThan(1.5);
  expect(promised).toMatch(/^Go on here at 0:3\d$/);
  await expect.poll(() => reports(mock).at(-1)!.body).toMatchObject({ order: 1 });
  expect(body(reports(mock).at(-1)!).viewing).toBeGreaterThan(body(reports(mock)[0]).viewing + 1);
  await context.close();
});

test("going on here starts where the other device is now, not where it was when this page was told", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  mock.position("ines", clip, 12, 900);
  await page.getByTestId("play-pause").click();
  await expect(page.getByTestId("go-on-here")).toHaveText("Go on here at 0:12");
  mock.position("ines", clip, 33, 900, 7); // it went on
  mock.viewings = 900;
  const before = reports(mock).length;
  await page.getByTestId("go-on-here").click();
  await video.reaches(33.3);
  await expect.poll(() => reports(mock).length).toBeGreaterThan(before);
  expect(reports(mock).slice(before).filter((c) => body(c).position < 33)).toEqual([]);
});

test("starting over before the first picture starts over", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  mock.position("ines", clip, 18);
  const video = await as("ines");
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Network.enable");
  const pieces = () => mock.watched.filter((w) => /^\d+p\/\d/.test(w.file)).map((w) => Number(/(\d{5})/.exec(w.file)![1]));
  await expect(page.getByTestId(`pick-up-${clip.id}`)).toBeVisible();
  await cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: 0.3e6 / 8, uploadThroughput: -1 });
  await open(page, clip);
  await expect.poll(pieces, { timeout: 20_000, intervals: [20] }).toContain(4); // the piece with 0:18 is on its way
  expect(await video.element.evaluate((v: HTMLVideoElement) => v.readyState)).toBe(0);
  await page.getByTestId("start-over").click();
  await cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1 });
  await video.reaches(0.5);
  expect((await video.now()).time).toBeLessThan(5);
  expect(pieces()).toContain(0);
});

// Somebody who knows where they want to go clicks while the player is still getting its first pieces. Each moment finds it in another state.
for (const ms of [0, 30, 60, 100, 160, 200, 300])
  test(`a jump ${ms} ms after the player asked for its first file goes there and plays on`, async ({ mock, as, page }) => {
    const clip = mock.clip("tomas", "Noise", { media: "noise" });
    const video = await as("ines");
    await open(page, clip);
    await expect.poll(() => mock.watched.some((w) => w.file === "master.m3u8"), { intervals: [5] }).toBe(true);
    await page.waitForTimeout(ms);
    await page.getByTestId("timeline").fill("12");
    await video.reaches(21); // past the pieces of the first moment, which are 4 s each
    expect((await video.now()).time).toBeLessThan(25);
  });

test("the timeline moved without a pointer, as assistive technology does, jumps", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  await page.getByTestId("timeline").fill("30");
  await video.reaches(30);
  expect((await video.now()).time).toBeLessThan(36);
  // Dragged, it jumps once: when it is let go.
  const jumps = reports(mock).length;
  const box = (await page.getByTestId("timeline").boundingBox())!;
  await page.mouse.move(box.x + box.width * 0.6, box.y + 20);
  await page.mouse.down();
  for (const to of [0.5, 0.4, 0.3, 0.2]) await page.mouse.move(box.x + box.width * to, box.y + 20);
  expect(reports(mock).length).toBe(jumps);
  await page.mouse.up();
  await expect.poll(async () => (await video.now()).time).toBeLessThan(16);
});

test("a page that is hidden or left reports where it was", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  await page.evaluate(() => {
    Object.defineProperty(document, "hidden", { configurable: true, get: () => true });
    document.dispatchEvent(new Event("visibilitychange"));
  });
  await expect.poll(() => reports(mock).length).toBe(1);
  await video.runs();
  const { time } = await video.now();
  await page.goto("about:blank");
  await expect.poll(() => reports(mock).length).toBe(2);
  expect(body(reports(mock)[1]).position).toBeGreaterThanOrEqual(time - 0.1);
  expect(body(reports(mock)[1]).order).toBe(2);
});

test("somebody else sits down: the last report is still the first one's", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  await page.getByTestId("switcher").click();
  await page.getByTestId("person-wil").click();
  await expect.poll(() => reports(mock, "ines").length).toBe(1);
  await expect(page.getByTestId("player")).toBeVisible();
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log")).toContainText("/viewings");
  await expect(page.getByTestId("request-log")).not.toContainText("/position");
  expect(mock.calls.filter((c) => c.path.endsWith("/viewings")).map((c) => c.person)).toEqual(["ines", "wil"]);
});

test("the position isn't being saved: said from the first failure until one is saved", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  mock.down.redis = true;
  await expect(page.getByTestId("position-not-saved")).toContainText("Your position isn't being saved right now", { timeout: 8000 });
  expect((await video.now()).paused).toBe(false);
  mock.down.redis = false;
  await expect(page.getByTestId("position-not-saved")).toHaveCount(0, { timeout: 8000 });
});

test("no viewing number: it plays from the start, says so, and asks again", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  mock.position("ines", clip, 25);
  let refused = 0;
  mock.instead = ({ path }) => (path.endsWith("/viewings") && refused++ < 1 ? { status: 503, code: "database-unavailable" } : undefined);
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  expect((await video.now()).time).toBeLessThan(5);
  await expect(page.getByTestId("position-not-saved")).toBeVisible();
  await expect(page.getByTestId("position-not-saved")).toHaveCount(0, { timeout: 14_000 });
  expect(refused).toBe(2);
  await expect(page.getByTestId("picked-up")).toContainText("You stopped at 0:25");
  await page.getByTestId("pick-up-now").click();
  await video.reaches(25);
  await expect.poll(() => reports(mock).length).toBeGreaterThan(0);
});

for (const status of [410, 403])
  test(`the address runs out (${status}): one fresh one, and the clip plays on`, async ({ mock, as, page }) => {
    const clip = mock.clip("tomas", "Noise", { media: "noise" });
    const video = await as("ines");
    await open(page, clip);
    await video.runs();
    const asked = () => mock.calls.filter((c) => c.path.endsWith("/watch")).length;
    expect(asked()).toBe(1);
    mock.expireTokens(status);
    await video.jump(40);
    await video.reaches(42);
    expect(mock.watched.some((w) => w.status === status)).toBe(true);
    expect(asked()).toBe(2);
    await expect(page.getByTestId("cant-load")).toHaveCount(0);
  });

test("storage away: what the edge has plays, the rest can't be loaded, and trying again helps", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Bars", { media: "bars" });
  const video = await as("ines");
  mock.down.storage = true;
  const at = Date.now();
  await open(page, clip);
  await expect(page.getByTestId("cant-load")).toContainText("This clip can't be loaded right now.", { timeout: 18_000 });
  console.log(`  said after ${((Date.now() - at) / 1000).toFixed(1)} s`);
  expect(mock.watched.filter((w) => w.file === "master.m3u8")).toHaveLength(3);
  mock.down.storage = false;
  await page.getByRole("button", { name: "Try again" }).click();
  await video.runs();
  await expect(page.getByTestId("cant-load")).toHaveCount(0);
});

test("an edge that never answers: said within 20 s", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Bars", { media: "bars" });
  await as("ines");
  mock.atTheEdge = ({ file }) => (file.endsWith(".jpg") ? undefined : "late");
  await open(page, clip);
  await expect(page.getByTestId("cant-load")).toBeVisible({ timeout: 20_000 });
});

test("pieces that fail in the middle: it plays what it has, and goes on when they come back", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await expect.poll(() => new Set(mock.watched.filter((w) => w.file.startsWith("sound/0")).map((w) => w.file)).size).toBeGreaterThanOrEqual(5);
  mock.atTheEdge = () => 504;
  await video.reaches(12);
  await expect(page.getByTestId("cant-load")).toHaveCount(0);
  mock.atTheEdge = null;
  await video.jump(32);
  await video.reaches(33);
});

test("trying again in the middle goes on from there, and never reports the beginning", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  mock.atTheEdge = () => 504;
  await video.element.evaluate((v: HTMLVideoElement) => void (v.currentTime = 35));
  await expect(page.getByTestId("cant-load")).toBeVisible({ timeout: 20_000 });
  await page.getByRole("button", { name: "Try again" }).click(); // still away
  await expect(page.getByTestId("clock")).toContainText("0:35");
  await page.waitForTimeout(6000);
  mock.atTheEdge = null;
  await page.getByRole("button", { name: "Try again" }).click();
  await video.reaches(35.5);
  await page.getByRole("link", { name: "Shelf", exact: true }).click();
  await expect(page.getByTestId(`pick-up-${clip.id}`)).toBeVisible();
  const positions = reports(mock).map((c) => body(c).position);
  expect(positions.slice(positions.findIndex((p) => p >= 35)).filter((p) => p < 35), positions.join()).toEqual([]);
});

test("opened by its address: a click plays it, and the keyboard moves it", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines", `/clips/${clip.id}`);
  await expect(page.getByTestId("player")).toBeVisible();
  await page.waitForTimeout(500);
  if ((await video.now()).paused) await page.getByTestId("play-now").click();
  await video.runs();
  await page.getByTestId("timeline").focus();
  await page.keyboard.press("End");
  await expect.poll(async () => (await video.now()).time).toBeGreaterThan(47);
  await page.keyboard.press("Home");
  for (let i = 0; i < 3; i++) await page.keyboard.press("ArrowRight");
  await expect.poll(async () => (await video.now()).time).toBeGreaterThanOrEqual(15);
  await page.keyboard.press(" ");
  await expect.poll(async () => (await video.now()).paused).toBe(true);
  await expect(page.getByTestId("timeline")).toHaveAttribute("aria-valuetext", /^1\d seconds of 48 seconds$/);
  expect(new URL(page.url()).pathname).toBe(`/clips/${clip.id}`);
});

test("a clip that isn't there, or isn't ready", async ({ mock, as, page }) => {
  const clip = mock.clip("mara", "Not yet", { status: "unfinished" });
  await as("ines", `/clips/${clip.id}`);
  await expect(page.getByTestId("not-found")).toContainText("There is no such clip");
  expect(mock.calls.filter((c) => c.path.endsWith("/viewings"))).toEqual([]);
  await page.getByTestId("switcher").click();
  await page.getByTestId("person-mara").click();
  await expect(page.getByTestId("not-ready")).toContainText("Only you can see it");
});

test("nothing secret is on the page or in its log", async ({ mock, as, page }) => {
  const clip = mock.clip("tomas", "Noise", { media: "noise" });
  const video = await as("ines");
  await open(page, clip);
  await video.runs();
  await page.getByTestId("behind-the-scenes-toggle").click();
  await page.getByTestId("all-calls").check();
  await expect(page.getByTestId("fact-edge")).toContainText(/piece \d+ came from the edge \((HIT|MISS)\); \d+p, \d+\.\d Mbit\/s measured/);
  await expect(page.getByTestId("fact-details-from-cache")).toBeVisible();
  const [text, links] = [await page.locator("body").innerText(), await page.locator("a").evaluateAll((all) => all.map((a) => (a as HTMLAnchorElement).href))];
  expect(text).not.toMatch(/secret|\/v\/|X-Amz/i);
  expect(links.join(" ")).not.toMatch(/secret|\/v\//);
  expect(links.some((l) => /^http:\/\/localhost:31130\/trace\/[0-9a-f]{32}$/.test(l))).toBe(true);
});
