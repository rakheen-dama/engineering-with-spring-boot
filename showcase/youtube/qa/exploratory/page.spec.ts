import type { Page, Request } from "@playwright/test";
import { fortyMegabytes, twelveSeconds } from "../support/files";
import { expect, test, type Device } from "../support/fixtures";
import { runs, savedPosition, sql } from "../support/stack";
import { by, within } from "../support/wait";

// The page, used the way people do when they are impatient, change their minds, or have it open twice.

/** Whatever the page says on its console as an error, or throws. Answers of 4xx and 5xx are written there by Chrome itself. */
const complaints = (page: Page) => {
  const all: string[] = [];
  page.on("pageerror", (e) => all.push(`threw ${e.message}`));
  page.on("console", (m) => m.type() === "error" && !/Failed to load resource/.test(m.text()) && all.push(m.text()));
  return all;
};
const announced = (page: Page) => {
  const all: Request[] = [];
  page.on("request", (r) => r.method() === "POST" && new URL(r.url()).pathname === "/api/uploads" && all.push(r));
  return all;
};
const titled = (title: string) => sql("SELECT id, status FROM clips WHERE title = :'t' AND status <> 'discarded'", { t: title });
const fill = async ({ app, page }: Device, path: string, title: string) => {
  await app.go("upload");
  await page.getByTestId("upload-file").setInputFiles(path);
  await page.getByTestId("upload-title").fill(title);
};
const unique = (title: string) => `QA page: ${title} ${Date.now() % 1e6}`;

test("the button pressed again and again, and Enter held down", async ({ journey }) => {
  const laptop = await journey.device("Mara");
  const wrong = complaints(laptop.page), asked = announced(laptop.page);
  const file = await twelveSeconds();
  for (const [how, press] of [
    ["five clicks", async () => laptop.page.getByTestId("upload-start").click({ clickCount: 5, delay: 5 })],
    ["Enter six times", async () => { await laptop.page.getByTestId("upload-title").focus(); for (let i = 0; i < 6; i++) await laptop.page.keyboard.press("Enter"); }],
  ] as const) {
    const title = unique(how);
    asked.length = 0;
    await fill(laptop, file.path, title);
    const finished = laptop.app.finished();
    await press();
    await finished;
    const made = await titled(title);
    expect(made.length, `${how}: one clip`).toBe(1);
    journey.remember(journey.mara, made[0][0]);
    expect(asked.length, `${how}: announced once`).toBe(1);
    await journey.mara.becomes(made[0][0], "ready", Date.now() + 60_000);
  }
  expect(wrong).toEqual([]);
});

test("back, forward, another screen and a reload in the middle of sending", async ({ journey }) => {
  const laptop = await journey.device("Mara");
  const { page, app, traffic } = laptop;
  const wrong = complaints(page);
  await traffic.limit(16);
  const { id } = await journey.upload(laptop, journey.mara, (await fortyMegabytes()).right, "back and forth");
  const stored = async () => (await journey.mara.get(`/api/uploads/${id}`)).stored.length as number;
  await within(30, "a part has arrived", async () => (await stored()) >= 1);
  await page.goBack();
  await expect(page.getByTestId("upload-title")).toHaveCount(0);
  const then = await stored();
  await within(30, "it goes on while another screen is shown", async () => (await stored()) > then);
  await page.goForward();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "sending");
  await app.go("bench");
  await app.card(id).click();
  await expect(page.getByTestId("still-unfinished")).toContainText("being uploaded from this page");

  const warned = page.waitForEvent("dialog").then((d) => (d.accept(), d.type()));
  await page.reload();
  expect(await warned, "the browser asks before it lets go").toBe("beforeunload");
  await expect(page.getByTestId("still-unfinished")).toContainText("Nobody sees this clip");
  const left = await stored();
  expect(left).toBeLessThan(8);
  await traffic.limit(null);
  await app.go("upload");
  await app.goOnWith(id, (await fortyMegabytes()).right);
  await expect(page.getByTestId("already-here")).toBeVisible();
  await journey.mara.becomes(id, "ready", Date.now() + 90_000);
  expect((await runs(id)).length).toBe(1);
  expect(wrong).toEqual([]);
});

test("the tab closed at each stage of an upload", async ({ journey }) => {
  const { mara } = journey;
  const file = await twelveSeconds();
  // Right after the button: the announcement may or may not have left.
  {
    const laptop = await journey.device("Mara");
    const title = unique("closed at the button");
    await fill(laptop, file.path, title);
    await laptop.page.getByTestId("upload-start").click({ noWaitAfter: true });
    await laptop.close();
    await new Promise((r) => setTimeout(r, 1500));
    const made = await titled(title);
    expect(made.length).toBeLessThanOrEqual(1);
    if (made[0]) {
      journey.remember(mara, made[0][0]);
      expect(["unfinished", "finishing", "uploaded", "processing", "ready"]).toContain(made[0][1]);
    }
    console.log(`  closed at the button: ${made[0]?.[1] ?? "nothing was opened"}`);
  }
  // All of it sent, and gone before "that was all": every part is there, and nobody finished it.
  {
    const laptop = await journey.device("Mara");
    await laptop.page.route(/\/finish$/, () => {}); // never answered, never sent on
    const { id } = await journey.upload(laptop, mara, file, "closed before the end");
    await within(30, "every part is there", async () => (await mara.get(`/api/uploads/${id}`)).stored.length === 1);
    await laptop.close();
    expect((await mara.clip(id)).status).toBe("unfinished");
    const again = await journey.device("Mara");
    await again.app.go("upload");
    await again.app.goOnWith(id, file);
    await expect(again.page.getByTestId("already-here")).toContainText("1 of 1 parts are already here");
    await mara.becomes(id, "ready", Date.now() + 60_000);
    expect(again.traffic.parts(id), "nothing was sent again").toEqual([]);
    await again.close();
  }
  // Between "that was all" and the answer.
  {
    const laptop = await journey.device("Mara");
    const asked = laptop.page.waitForRequest(/\/finish$/);
    const { id } = await journey.upload(laptop, mara, file, "closed at the end");
    await asked;
    await laptop.close();
    await new Promise((r) => setTimeout(r, 2000));
    const { status } = await mara.clip(id);
    console.log(`  closed while it was finishing: ${status}`);
    if (status !== "unfinished") await mara.becomes(id, "ready", Date.now() + 60_000);
  }
});

test("two tabs of one maker go on with the same upload", async ({ journey }) => {
  const { mara } = journey;
  const files = await fortyMegabytes();
  const first = await journey.device("Mara");
  await first.traffic.limit(16);
  const { id } = await journey.upload(first, mara, files.right, "in two tabs");
  await within(30, "a part has arrived", async () => (await mara.get(`/api/uploads/${id}`)).stored.length >= 1);
  const second = await journey.device("Mara");
  await second.traffic.limit(16);
  await second.app.go("upload");
  await second.app.goOnWith(id, files.right);
  await mara.becomes(id, "ready", Date.now() + 120_000);
  for (const d of [first, second]) {
    await expect(d.page.getByTestId("sending"), `${d.name} knows that it is finished`).toHaveAttribute("data-phase", "done", { timeout: 20_000 });
    console.log(`  ${d.name}: ${d.traffic.parts(id).length} parts sent`);
  }
  expect((await runs(id)).length).toBe(1);
  // Discarded in one while the other sends.
  const third = await journey.upload(first, mara, files.right, "discarded elsewhere");
  await within(30, "a part has arrived", async () => (await mara.get(`/api/uploads/${third.id}`)).stored.length >= 1);
  await mara.call("DELETE", `/api/uploads/${third.id}`);
  await expect(first.page.getByTestId("sending"), "the other tab stops by itself").toHaveCount(0, { timeout: 40_000 });
});

test("one person, two tabs and another device, all playing", async ({ journey }) => {
  const { ines } = journey;
  const clip = await journey.clipA();
  const [one, two] = [await journey.device("Ines"), await journey.device("Ines")];
  const wrong = [...[one, two].map((d) => complaints(d.page))];
  await one.app.play(clip);
  await one.player.jump(10);
  await one.player.watch(6);
  await two.app.play(clip); // while the first still plays
  await two.player.jump(40);
  await expect(one.app.carriedOn(), "the first gives way").toBeVisible({ timeout: 15_000 });
  expect((await one.player.now()).paused).toBe(true);
  // Taken back and forth, as fast as a person can.
  for (const [to, from] of [[one, two], [two, one], [one, two]] as const) {
    await to.page.getByTestId("go-on-here").click();
    await expect(from.app.carriedOn()).toBeVisible({ timeout: 15_000 });
    await expect(to.app.carriedOn()).toHaveCount(0);
    expect((await to.player.now()).paused, "only one plays").toBe(false);
    expect((await from.player.now()).paused).toBe(true);
  }
  await one.player.press("pause");
  const at = (await one.player.now()).time;
  await within(10, "Postgres has the place of the one that played last", async () => Math.abs((await savedPosition("ines", clip))! - at) < 0.5);
  // A second tab in the same browser window: opening it changes nothing until it plays.
  const tab = await one.page.context().newPage();
  await tab.goto("/");
  await tab.getByTestId("be-ines").click();
  await expect(tab.getByTestId(`pick-up-${clip}`)).toBeVisible();
  await tab.close();
  expect((await ines.leftOff(clip)).position).toBeCloseTo(at, 0);
  expect(wrong.flat()).toEqual([]);
});

test("jumping about, reloading and closing while a clip plays", async ({ journey }) => {
  const { wil } = journey;
  const clip = await journey.clipA();
  const laptop = await journey.device("Wil");
  const { page, app, player } = laptop;
  const wrong = complaints(page);
  await app.play(clip);
  await player.expectRunning(Date.now() + 10_000);
  const timeline = page.getByTestId("timeline");
  await timeline.focus();
  for (let i = 0; i < 40; i++) await page.keyboard.press(i % 3 === 2 ? "ArrowLeft" : "ArrowRight");
  for (const key of ["End", "Home", "PageUp", "PageUp"]) await page.keyboard.press(key);
  await by(Date.now() + 15_000, "it plays on from there", async () => {
    const n = await player.now();
    return !n.paused && n.time > 60.5 && n.ahead > 1;
  }).catch(async (e) => { throw new Error(`${e.message}; it is ${JSON.stringify(await player.now())}`); });
  // Reload: goes on where it was. Close: the last place is saved.
  const before = (await player.now()).time;
  await page.reload();
  const again = await by(Date.now() + 15_000, "it is back where it was", async () => {
    const n = await player.now().catch(() => null);
    return n && n.pictures > 0 && n.time > 1 && n;
  });
  expect(Math.abs(again.time - before), `reloaded at ${before.toFixed(1)} s, back at ${again.time.toFixed(1)} s`).toBeLessThan(4);
  if ((await player.now()).paused) await player.press("play");
  await player.watch(2);
  const last = (await player.now()).time;
  await page.close({ runBeforeUnload: true });
  await within(12, "the place it was closed at is saved", async () => {
    const { position } = await wil.leftOff(clip);
    return position !== null && Math.abs(position - last) < 1.5;
  });
  expect(wrong).toEqual([]);
});

test("switching person quickly, everywhere", async ({ journey }) => {
  const clip = await journey.clipA();
  const laptop = await journey.device("Ines");
  const { page, app, player } = laptop;
  const wrong = complaints(page);
  const sent: { who: string; path: string }[] = [];
  await app.play(clip);
  await player.expectRunning(Date.now() + 10_000);
  page.on("request", (r) => r.url().includes("/api/") && sent.push({ who: r.headers()["x-acting-as"], path: new URL(r.url()).pathname }));
  for (const name of ["Wil", "Mara", "Ines", "Tomas", "Wil", "Ines", "Wil"] as const) await app.actAs(name);
  await page.waitForTimeout(6000);
  sent.length = 0;
  await page.waitForTimeout(6000);
  expect([...new Set(sent.map((s) => s.who))], "only the last one is asked for").toEqual(["wil"]);
  await expect(page.getByTestId("player")).toHaveCount(1);
  // From a maker's own page to a learner: not left on a page that isn't theirs.
  await app.actAs("Mara");
  await app.go("bench");
  await app.actAs("Ines");
  await expect(page.getByTestId("shelf")).toBeAttached();
  expect(wrong).toEqual([]);
});

test("by keyboard alone", async ({ journey }) => {
  const clip = await journey.clipA();
  const { page, player } = await journey.device("Wil");
  await page.goto("/");
  const focused = () => page.evaluate(() => document.activeElement?.getAttribute("data-testid") ?? document.activeElement?.getAttribute("aria-label") ?? document.activeElement?.textContent?.trim().slice(0, 40) ?? "");
  const ringed = () => page.evaluate(() => {
    const el = document.activeElement as HTMLElement;
    const seen = (e: Element | null) => !!e && getComputedStyle(e).outlineStyle !== "none" && parseFloat(getComputedStyle(e).outlineWidth) > 0 && getComputedStyle(e).outlineColor !== "rgba(0, 0, 0, 0)" || (!!e && getComputedStyle(e).boxShadow !== "none");
    return seen(el) || seen(el.nextElementSibling) || seen(el.closest("label"));
  });
  const tabTo = async (id: RegExp, most = 60) => {
    const bare: string[] = [];
    for (let i = 0; i < most; i++) {
      await page.keyboard.press("Tab");
      if (!(await ringed())) bare.push(await focused());
      if (id.test(await focused())) return bare;
    }
    throw new Error(`no way to ${id} by Tab`);
  };
  const bare: string[] = [];
  bare.push(...(await tabTo(/^switcher$/)));
  await page.keyboard.press("Enter");
  await page.keyboard.press("ArrowDown");
  await page.keyboard.press("Escape");
  const pressed = Date.now(), atOnce = await focused();
  await within(1, "Escape gives the focus back", async () => (await focused()) === "switcher", 10); // the menu hands it back a moment later
  console.log(`  after Escape: ${atOnce === "switcher" ? "back at once" : `"${atOnce}" at first, back within ${Date.now() - pressed} ms`}`);
  bare.push(...(await tabTo(new RegExp(`^(clip|pick-up)-${clip}$`))));
  await page.keyboard.press("Enter");
  await player.expectRunning(Date.now() + 15_000).catch(() => {});
  bare.push(...(await tabTo(/^timeline$/)));
  const before = (await player.now()).time;
  await page.keyboard.press("ArrowRight");
  await page.keyboard.press("ArrowRight");
  await within(8, "two steps on", async () => (await player.now()).time > before + 8);
  await page.keyboard.press(" ");
  const paused = (await player.now()).paused;
  await page.keyboard.press(" ");
  await within(3, "the space bar toggles", async () => (await player.now()).paused !== paused);
  bare.push(...(await tabTo(/^play-pause$/)));
  await tabTo(/turn the sound off/);
  console.log(`  focused without a visible ring: ${[...new Set(bare)].join(", ") || "nothing"}`);
  expect([...new Set(bare)]).toEqual([]);
});

const screens = ["/", "/upload", "/bench", "OWN", "WATCH", "/nowhere"];
for (const [name, width, height] of [["phone", 375, 740], ["narrow", 320, 640], ["desk", 1440, 900]] as const)
  test(`every screen, both themes, ${name}`, async ({ journey }) => {
    const clip = await journey.clipA();
    const { page } = await journey.device("Mara");
    await page.setViewportSize({ width, height });
    for (const theme of ["light", "dark"]) {
      await page.evaluate((t) => localStorage.setItem("theme", t), theme);
      for (const screen of screens) {
        const path = screen === "OWN" ? `/bench/${clip}` : screen === "WATCH" ? `/clips/${clip}` : screen;
        await page.goto(path);
        await expect(page.getByTestId("switcher")).toContainText("Mara");
        await page.locator("main").locator("h1, h2, p").first().waitFor({ state: "attached" });
        await page.waitForTimeout(700);
        expect(await page.evaluate(() => document.documentElement.getAttribute("data-theme") ?? "light"), "the theme is kept").toBe(theme);
        const out = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
        await page.screenshot({ path: test.info().outputPath(`${name}-${theme}-${screen.replaceAll("/", "") || "shelf"}.png`) });
        expect.soft(out, `${screen} sticks out sideways at ${width}px`).toBeLessThanOrEqual(0);
      }
      await page.getByTestId("behind-the-scenes-toggle").click();
      await page.screenshot({ path: test.info().outputPath(`${name}-${theme}-panel.png`) });
    }
  });

test("nothing on the page gives a permission away", async ({ journey }) => {
  const clip = await journey.clipA();
  const laptop = await journey.device("Mara");
  const { page, app } = laptop;
  await journey.upload(laptop, journey.mara, await twelveSeconds(), "what the panel shows");
  await app.finished().catch(() => {});
  await page.getByTestId("behind-the-scenes-toggle").click();
  await page.getByTestId("all-calls").check();
  const texts = [await page.locator("body").innerText()];
  await page.getByTestId("behind-the-scenes-toggle").click();
  await app.go("shelf");
  await app.play(clip);
  await page.waitForTimeout(6000);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await page.getByTestId("all-calls").check();
  texts.push(await page.locator("body").innerText());
  const kept = await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }, document.cookie, location.href]));
  for (const text of [...texts, kept]) expect(text).not.toMatch(/X-Amz|Signature=|uploadId=|\/v\/[A-Za-z0-9_-]{22}\//);
  console.log(`  kept in the browser: ${kept.replace(/[0-9a-f-]{36}/g, "<id>")}`);
});

test("titles that are hard to show", async ({ journey }) => {
  const { mara } = journey;
  const file = await twelveSeconds();
  const laptop = await journey.device("Mara");
  const { page, app } = laptop;
  await page.setViewportSize({ width: 375, height: 740 });
  for (const title of ["W".repeat(100), '<img src=x onerror="document.title=1">', "陶芸 👩🏽‍🏭 мастерская עברית", "&amp; %s ${x} {{y}}"]) {
    const { id } = await mara.json("POST", "/api/uploads", { title, summary: title.slice(0, 100), sizeBytes: file.bytes, fingerprint: file.fingerprint }).then((u) => ({ id: u.clipId }));
    journey.remember(mara, id);
    await app.go("bench");
    await expect(app.card(id)).toContainText(title.slice(0, 20));
    const out = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    expect.soft(out, `${title.slice(0, 20)} sticks out`).toBeLessThanOrEqual(0);
    await app.card(id).click();
    expect.soft(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(0);
    await mara.call("DELETE", `/api/uploads/${id}`);
    await app.go("shelf");
  }
  expect(await page.title()).not.toBe("1");
});
