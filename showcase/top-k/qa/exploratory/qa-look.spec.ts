// The independent QA: a picture of every screen at a phone's, a desktop's and a wall's size, light and dark; the way through it with the keyboard
// alone; and the wall left alone. For looking at; only what is measurable is checked.
//   QA_RUN=<folder> npx playwright test -c exploratory/playwright.config.ts qa-look
import { test, expect, type Page } from "@playwright/test";
import { setTimeout as sleep } from "node:timers/promises";
import { ask } from "./qa-books.ts";
import { kill, ready, start, until } from "./qa-parts.ts";

const sizes = { phone: [390, 844], desktop: [1440, 900], wall: [1920, 1080] } as const;
const sideways = (page: Page) => page.evaluate(() => [document.documentElement.scrollWidth - innerWidth, [...document.querySelectorAll("body *")].filter((e) => { const r = e.getBoundingClientRect(); return r.width && r.right > innerWidth + 1 && getComputedStyle(e).position !== "fixed"; }).length]);
test.beforeEach(async () => until(90_000, "ready", ready));

for (const scheme of ["light", "dark"] as const) for (const size of ["phone", "desktop"] as const)
  test(`every screen, ${size}, ${scheme}`, async ({ browser }, info) => {
    const c = await browser.newContext({ viewport: { width: sizes[size][0], height: sizes[size][1] }, colorScheme: scheme, hasTouch: size === "phone", isMobile: size === "phone", deviceScaleFactor: size === "phone" ? 2 : 1 });
    const page = await c.newPage(); await page.goto("/"); await page.evaluate((s) => localStorage.setItem("theme", s), scheme);
    let n = 0; const shot = async (name: string, whole = false) => { const s = await sideways(page); if (s[0] > 0) console.log(`    ${name}: ${s[0]} px wider than the screen`); await page.screenshot({ path: info.outputPath(`${String(++n).padStart(2, "0")}-${name}-${size}-${scheme}.png`), fullPage: whole }); };
    await ask("PUT", "/api/demo/lending", { body: '{"loansPerSecond":80}' });
    const day = (await ask("GET", "/v1/sheets")).body.sheets.find((s: any) => s.kind === "day");
    for (const [name, address] of [["board", "/"], ["today", "/?window=today"], ["ever", "/?window=ever"], ["title", "/?title=hw-0001"], ["title-unknown", "/?title=nobody-has-lent-this-one"], ["sheets", "/sheets"], ["sheet", `/sheets/day/${day.id}`], ["sheet-gone", "/sheets/day/2020-01-01"], ["counting", "/counting"], ["desks", "/desks"], ["nowhere", "/nothing"]]) { await page.goto(address); await sleep(2600); await shot(name, name === "desks" || name === "counting"); }
    await page.goto("/"); await sleep(2500); await page.getByTestId("behind-the-scenes").locator("button").first().click().catch(() => {}); await sleep(2500); await shot("behind-the-scenes");
    await page.goto("/desks"); await page.getByTestId("van-away").click(); await page.getByTestId("lose-answers").click(); await sleep(4000); await page.getByTestId("van-back").click(); await sleep(500); await page.getByTestId("lend-stop").click(); await page.getByTestId("compare").click(); await expect(page.getByTestId("comparison")).toHaveAttribute("data-status", "done", { timeout: 60_000 }); await shot("compared", true);
    if (scheme === "light") {
      await kill("loan-counter"); await page.goto("/"); await expect(page.getByTestId("freshness")).toHaveAttribute("data-state", "stopped", { timeout: 20_000 }); await shot("stopped"); await page.goto("/counting"); await sleep(2500); await shot("counting-stopped", true); await page.goto("/?window=ever"); await sleep(2500);
      await kill("top-titles"); await expect(page.getByTestId("freshness")).toHaveAttribute("data-state", "offline", { timeout: 12_000 }); await shot("offline"); await page.reload(); await sleep(4500); await shot("offline-never-had");
      await start("loan-counter", "top-titles");
    }
    await c.close();
  });

for (const scheme of ["light", "dark"] as const)
  test(`the wall, ${scheme}`, async ({ browser }, info) => {
    for (const [w, h] of [[1920, 1080], [3840, 2160], [1080, 1920], [1280, 720]]) {
      const c = await browser.newContext({ viewport: { width: w, height: h }, colorScheme: scheme }); const page = await c.newPage();
      await page.goto("/?wall=1"); await page.evaluate((s) => localStorage.setItem("theme", s), scheme); await page.reload(); await sleep(6500);
      await page.screenshot({ path: info.outputPath(`wall-${w}x${h}-${scheme}.png`) });
      console.log(`    ${w}x${h}: ${await page.locator('[data-testid^="row-"]').count()} titles, sideways ${await sideways(page)}`); await c.close();
    }
  });

test("with the keyboard alone", async ({ page }, info) => {
  const stop = () => page.evaluate(() => { const e = document.activeElement as HTMLElement, s = getComputedStyle(e), r = e.getBoundingClientRect(); return { what: `${e.tagName.toLowerCase()} ${e.dataset.testid ?? ""} "${(e.getAttribute("aria-label") ?? e.innerText ?? "").replace(/\s+/g, " ").slice(0, 50)}"`, ring: s.outlineStyle !== "none" && parseFloat(s.outlineWidth) > 0 || s.boxShadow !== "none", seen: r.width > 0 && r.top >= 0 && r.bottom <= innerHeight + 1 }; });
  const walk = async (address: string, most: number) => { await page.goto(address); await sleep(2500); const all: string[] = []; for (let i = 0; i < most; i++) { await page.keyboard.press("Tab"); const s = await stop(); all.push(`${s.what}${s.ring ? "" : " NO RING"}${s.seen ? "" : " OUT OF SIGHT"}`); if (s.what.startsWith("body")) break; } console.log(`    ${address}\n${all.map((a) => `        ${a}`).join("\n")}`); };
  await walk("/", 18); await walk("/desks", 24); await walk("/sheets", 14); await walk("/?wall=1", 8);
  await page.goto("/"); await sleep(2500);
  await page.getByTestId("tab-last-60-minutes").focus(); await page.keyboard.press("ArrowRight"); await sleep(1500); console.log(`    right: ${(await stop()).what}, ${page.url()}`); await page.keyboard.press("ArrowLeft"); await page.keyboard.press("ArrowLeft"); await sleep(1500); console.log(`    left twice: ${(await stop()).what}, ${page.url()}`);
  await page.keyboard.press("Tab"); await page.keyboard.press("Tab"); await sleep(200); const row = await stop(); await page.keyboard.press("Enter"); await sleep(1500); console.log(`    ${row.what}, Enter: ${page.url()}, now at ${(await stop()).what}`); await page.screenshot({ path: info.outputPath("keyboard-title.png") }); await page.keyboard.press("Escape"); await sleep(600); console.log(`    Escape: ${page.url()}, back at ${(await stop()).what}`);
  await page.goBack(); await sleep(1000); console.log(`    back: ${page.url()}, panel ${await page.getByTestId("title-panel").count()}`);
});

test("the wall left alone", async ({ page }) => {
  const minutes = Number(process.env.QA_WALL_MINUTES ?? 10), errors: string[] = []; page.on("pageerror", (e) => errors.push(e.message));
  await page.setViewportSize({ width: 1920, height: 1080 }); await page.goto("/?wall=1"); await sleep(3000);
  const cdp = await page.context().newCDPSession(page); await cdp.send("Performance.enable");
  const size = async () => { await cdp.send("HeapProfiler.collectGarbage"); const m = Object.fromEntries((await cdp.send("Performance.getMetrics")).metrics.map((x) => [x.name, x.value])); return `${(m.JSHeapUsedSize / 1e6).toFixed(1)} MB, ${m.Nodes} nodes, ${m.JSEventListeners} listeners`; };
  const seen: [number, string][] = [], states = new Map<string, number>(), sizesSeen = [await size()], from = Date.now(); let wrong = 0;
  for (let i = 0; Date.now() - from < minutes * 60_000; i++) {
    const now = await page.evaluate(() => { const b = document.querySelector<HTMLElement>('[data-testid="board"]'); return { w: b?.dataset.window ?? "none", rows: document.querySelectorAll('[data-testid^="row-"]').length, state: document.querySelector('[data-testid="freshness"]')?.getAttribute("data-state") ?? "none" }; });
    if (seen.at(-1)?.[1] !== now.w) seen.push([Date.now() - from, now.w]); states.set(now.state, (states.get(now.state) ?? 0) + 1); if (!now.rows) wrong++;
    if (i % 300 === 299) sizesSeen.push(await size()); await sleep(200);
  }
  const gaps = seen.slice(1).map(([t], i) => Math.round((t - seen[i][0]) / 100) / 10);
  console.log(`    ${seen.length} windows, every ${Math.min(...gaps.slice(1))} to ${Math.max(...gaps)} s; order ${seen.slice(0, 5).map((s) => s[1])}; states ${[...states]}; looks without rows ${wrong}\n    ${sizesSeen.join("\n    ")}`);
  expect(errors).toEqual([]); expect(wrong).toBe(0);
});
