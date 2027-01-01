// The independent QA: the pages while the network, the clock or a part of Dueslip isn't as it should be. Held against the API, asked from outside
// the browser at the same time. On the running app.
import { test, expect, type BrowserContext, type Page } from "@playwright/test";
import { setTimeout as sleep } from "node:timers/promises";
import { ask, Books } from "./qa-books.ts";
import { close, kill, open, ready, start, freeze, thaw, until } from "./qa-parts.ts";

interface Look { at: number; state: string | null; line: string; window: string | null; revision: number; upTo: number; loans: number; rows: number; waking: boolean; none: boolean }
/** Looks at the page five times a second, by a clock that nobody has set wrong. */
async function watch(page: Page) {
  await page.addInitScript(() => {
    const w = window as any; w.looks = [];
    setInterval(() => {
      const f = document.querySelector('[data-testid="freshness"]'), b = document.querySelector('[data-testid="board"]') as HTMLElement | null;
      w.looks.push({ at: performance.timeOrigin + performance.now(), state: f?.getAttribute("data-state") ?? null, line: f?.textContent ?? "", window: b?.dataset.window ?? null, revision: Number(b?.dataset.revision ?? 0), upTo: Date.parse(b?.dataset.countedUpTo ?? "") || 0, loans: Number(b?.dataset.loans ?? 0), rows: document.querySelectorAll('[data-testid^="row-"]').length, waking: false, none: !!document.querySelector('[data-testid="no-figures"]') });
    }, 200);
  });
}
const looks = (page: Page) => page.evaluate(() => (window as any).looks as Look[]);
/** What no page may ever do. `live` for so long after the last answer: the question's 5 s and the pause of 2.2 s on top of 10 s. */
function judge(all: Look[], what: string) {
  const wrong: string[] = []; let last: Look | undefined;
  for (const l of all) {
    if (l.state === "live" && l.at - l.upTo > 17_700) wrong.push(`live at ${new Date(l.at).toISOString()} with figures of ${new Date(l.upTo).toISOString()}`);
    if (last && last.window === l.window && l.revision && last.revision > l.revision) wrong.push(`revision ${last.revision} -> ${l.revision}`);
    if (last && last.window === l.window && l.upTo && last.upTo > l.upTo) wrong.push(`counted up to went back`);
    if (last?.rows && last.window === l.window && !l.rows) wrong.push("the rows were gone");
    if (l.revision) last = l;
  }
  expect(wrong.slice(0, 5), what).toEqual([]);
}
const shows = async (page: Page, state: string, seconds: number) => { const from = Date.now(); await expect(page.getByTestId("freshness"), `the page says ${state}`).toHaveAttribute("data-state", state, { timeout: seconds * 1000 }); return (Date.now() - from) / 1000; };
/** The page has what the API says, of one revision. */
async function agrees(page: Page, window: string) {
  for (let i = 0; i < 12; i++) {
    const [b, shown] = [await ask("GET", `/v1/board/${window}`), await page.getByTestId("board").evaluate((e) => ({ ...({ ...(e as HTMLElement).dataset } as Record<string, string>), rows: [...e.querySelectorAll<HTMLElement>('[data-testid^="row-"]')].map((r) => `${r.dataset.rank} ${r.dataset.testid!.slice(4)} ${r.dataset.loans}`) } as Record<string, any>))];
    if (Number(shown.revision) !== b.body.revision) { await sleep(300); continue; }
    expect(shown.window).toBe(window); expect(Number(shown.loans)).toBe(b.body.loans); expect(shown.countedUpTo).toBe(b.body.countedUpTo);
    expect(shown.rows.sort(), "the rows are the API's").toEqual(b.body.titles.map((t: any) => `${t.rank} ${t.titleId} ${t.loans}`).sort());
    return;
  }
  throw new Error("never the same revision");
}
const lend = (n: number) => ask("PUT", "/api/demo/lending", { body: JSON.stringify({ loansPerSecond: n }) });
test.beforeEach(async () => { await until(90_000, "ready", ready); await lend(50); });
test.afterAll(async () => { await lend(0); });

for (const away of [5, 20, 40]) for (const how of ["cut", "stalled"] as const)
  test(`the network is ${how} for ${away} s`, async ({ page, context }) => {
    await watch(page); await page.goto("/"); await shows(page, "live", 15);
    const from = Date.now(); let hang = true;
    if (how === "cut") await context.setOffline(true); else await context.route("**/v1/**", async (r) => { if (!hang) return r.continue(); /* never */ });
    const off = await shows(page, "offline", 9);
    await expect(page.getByTestId("freshness")).toContainText(/Can.t reach the board\. Figures from \d\d:\d\d:\d\d/);
    // Somebody goes on using it meanwhile.
    await page.getByTestId("tab-today").click(); await sleep(1000);
    const mid = await page.evaluate(() => ({ tab: document.querySelector('[role=tab][aria-selected=true]')?.id, board: (document.querySelector('[data-testid=board]') as HTMLElement)?.dataset.window, none: !!document.querySelector('[data-testid=no-figures]') }));
    await sleep(Math.max(0, from + away * 1000 - Date.now()));
    if (how === "cut") await context.setOffline(false); else { hang = false; await context.unroute("**/v1/**"); }
    const back = await shows(page, "live", 12);
    await expect(page.getByTestId("board")).toHaveAttribute("data-window", "today"); await agrees(page, "today");
    judge(await looks(page), "all the while");
    console.log(`    offline after ${off.toFixed(1)} s, live ${back.toFixed(1)} s after it was back; meanwhile ${JSON.stringify(mid)}`);
  });

for (const late of [1500, 3000, 4500, 7000])
  test(`answers come ${late} ms late`, async ({ page, context }) => {
    await watch(page);
    await context.route("**/v1/**", async (r) => { await sleep(late); await r.continue().catch(() => {}); });
    await page.goto("/"); await sleep(late + 2000);
    for (const w of ["today", "ever", "this-month", "today", "last-60-minutes"]) { await page.getByTestId(`tab-${w}`).click(); await sleep(700); }
    await sleep(late + 6000);
    const state = await page.getByTestId("freshness").getAttribute("data-state").catch(() => null);
    const all = await looks(page); judge(all, "all the while");
    const heading = await page.locator("h1").innerText(), shown = all.at(-1)!;
    console.log(`    ends ${state}; "${heading}", window ${shown.window}, rows ${shown.rows}; states seen ${[...new Set(all.map((l) => l.state))]}`);
    if (late < 5000) { expect(shown.window).toBe("last-60-minutes"); expect(state).toBe("live"); } else expect(state).toBe("offline");
  });

test("answers overtake each other", async ({ page, context }) => {
  await watch(page);
  await context.route("**/v1/**", async (r) => { const a = await r.fetch().catch(() => null); await sleep(Math.random() * 4000); if (a) await r.fulfill({ response: a }).catch(() => {}); });
  await page.goto("/"); await sleep(3000);
  for (let i = 0; i < 25; i++) { await page.getByTestId(`tab-${["today", "ever", "this-month", "last-60-minutes"][Math.floor(Math.random() * 4)]}`).click(); await sleep(Math.random() * 1500); }
  await page.getByTestId("tab-ever").click(); await sleep(9000);
  judge(await looks(page), "all the while"); expect((await looks(page)).at(-1)!.window).toBe("ever");
});

for (const [hours, zone] of [[1, "America/Los_Angeles"], [-1, "Asia/Kolkata"], [30 * 24, "Pacific/Auckland"]] as const)
  test(`a clock ${hours} h off in ${zone}`, async ({ browser }) => {
    const plain = await browser.newContext(), odd = await browser.newContext({ timezoneId: zone, locale: "en-US" });
    await odd.addInitScript((off) => { const Real = Date; (globalThis as any).Date = class extends Real { constructor(...a: any[]) { if (a.length) super(...(a as [any])); else super(Real.now() + off); } static now() { return Real.now() + off; } }; }, hours * 3600_000);
    const [a, b] = [await plain.newPage(), await odd.newPage()];
    for (const address of ["/", "/?window=today", "/sheets", "/?title=hw-0001", "/sheets/day/2026-12-31", "/counting"]) {
      await a.goto(address); await b.goto(address); await sleep(2500);
      const text = async (p: Page) => (await p.locator("main").innerText()).split("\n").filter((l) => /\d\d:\d\d|January|December|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|since|seconds? ago/.test(l)).map((l) => l.replace(/up to \d+ seconds? ago/, "up to N s ago").replace(/\d\d:\d\d:\d\d/g, "T").replace(/[\d,]+ loans?/g, "N loans")); // the two may be a publication apart
      expect(await text(b), address).toEqual(await text(a));
      const s = b.getByTestId("freshness").first(); if (address === "/" ) await expect(s).toHaveAttribute("data-state", "live");
    }
    await plain.close(); await odd.close();
  });

test("two windows at once, one hidden for a while", async ({ context }) => {
  const [a, b] = [await context.newPage(), await context.newPage()];
  await watch(a); await watch(b);
  await a.goto("/?window=ever"); await b.goto("/?window=ever"); await shows(a, "live", 15); await shows(b, "live", 15);
  await a.evaluate(() => { Object.defineProperty(document, "visibilityState", { configurable: true, get: () => "hidden" }); Object.defineProperty(document, "hidden", { configurable: true, get: () => true }); document.dispatchEvent(new Event("visibilitychange")); });
  let asked = 0; a.on("request", (r) => { if (r.url().includes("/v1/board")) asked++; });
  await sleep(15_000); expect(asked, "a hidden page doesn't ask").toBeLessThanOrEqual(1);
  await a.evaluate(() => { Object.defineProperty(document, "visibilityState", { configurable: true, get: () => "visible" }); Object.defineProperty(document, "hidden", { configurable: true, get: () => false }); document.dispatchEvent(new Event("visibilitychange")); });
  const first = await a.getByTestId("freshness").evaluate((e) => [e.getAttribute("data-state"), e.textContent]);
  console.log(`    right after it is shown again: ${first}`);
  await shows(a, "live", 4); await agrees(a, "ever"); await agrees(b, "ever");
});

test("shown again after 30 s, and the answers are slow", async ({ page, context }) => {
  await watch(page); await page.goto("/?window=ever"); await shows(page, "live", 15);
  const turn = (to: "hidden" | "visible") => page.evaluate((to) => { Object.defineProperty(document, "visibilityState", { configurable: true, get: () => to }); Object.defineProperty(document, "hidden", { configurable: true, get: () => to === "hidden" }); document.dispatchEvent(new Event("visibilitychange")); }, to);
  await turn("hidden"); await sleep(30_000); await context.route("**/v1/**", async (r) => { await sleep(3000); await r.continue().catch(() => {}); });
  await turn("visible"); await sleep(300);
  const said = await page.getByTestId("freshness").evaluate((e) => `${e.getAttribute("data-state")}: ${e.parentElement!.innerText}`); console.log(`    ${said.replace(/\s+/g, " ")}`);
  expect(said).not.toMatch(/live/); await shows(page, "live", 5);
  // And a page that was asleep, timers and all, as with a closed laptop.
  await context.unroute("**/v1/**"); await sleep(3000); const cdp = await context.newCDPSession(page); await cdp.send("Page.setWebLifecycleState", { state: "frozen" }); await sleep(30_000); await cdp.send("Page.setWebLifecycleState", { state: "active" }); await sleep(3000); await agrees(page, "ever"); await expect(page.getByTestId("freshness")).toHaveAttribute("data-state", "live");
});

test("the mouse lies on the list, and the books are compared with the van away and the line cut", async ({ page }) => {
  await ask("PUT", "/api/demo/lending", { body: '{"loansPerSecond":400}' });
  await page.goto("/?window=last-60-minutes"); await shows(page, "live", 15); const box = (await page.getByTestId("board").locator("ol").boundingBox())!;
  await page.mouse.move(box.x + 50, box.y + 50); await sleep(20_000);
  const held = await page.getByTestId("board").innerText(); expect(held).toContain("The rows hold still while you are on them"); await page.mouse.move(2, 2); await sleep(600); await agrees(page, "last-60-minutes");
  const order = await page.locator('[data-testid^="row-"]').evaluateAll((all) => all.map((r) => [Number((r as HTMLElement).dataset.rank), r.getBoundingClientRect().x * 10_000 + r.getBoundingClientRect().y]).slice(0, 10).sort((a, b) => a[0] - b[0]).map((x) => x[1])); expect(order).toEqual([...order].sort((a, b) => a - b));
  await page.goto("/desks"); await page.getByTestId("van-away").click(); await sleep(5000); await page.getByTestId("compare").click(); await expect(page.getByTestId("comparison")).toHaveAttribute("data-status", "done", { timeout: 70_000 }); console.log(`    van away: ${(await page.getByTestId("comparison").innerText()).replace(/\s+/g, " ")}`);
  await page.getByTestId("line-cut").click(); await sleep(4000); const id = await page.getByTestId("comparison").getAttribute("data-id"); await page.getByTestId("compare").click(); await expect(page.getByTestId("comparison")).not.toHaveAttribute("data-id", id!); await expect(page.getByTestId("comparison")).not.toHaveAttribute("data-status", "running", { timeout: 70_000 }); console.log(`    line cut: ${(await page.getByTestId("comparison").innerText()).replace(/\s+/g, " ")}`);
  await page.getByTestId("line-reconnect").click(); await page.getByTestId("van-back").click(); await page.getByTestId("lend-stop").click(); await expect.poll(async () => (await ask("GET", "/api/demo/desks")).body.loans.toHandIn, { timeout: 60_000 }).toBe(0);
  await page.getByTestId("compare").click(); await sleep(1000); await expect(page.getByTestId("comparison")).toHaveAttribute("data-status", "done", { timeout: 70_000 }); console.log(`    all back: ${(await page.getByTestId("comparison").innerText()).replace(/\s+/g, " ")}`); for (const w of ["ever", "today", "this-month"]) await expect(page.getByTestId(`comparison-${w}`)).toHaveAttribute("data-differ", "0");
});

test("a reload at every state", async ({ page }) => {
  await watch(page); const seen: string[] = [];
  const look = async (what: string) => { await page.goto("/?window=ever"); await sleep(2500); seen.push(`${what}: ${await page.getByTestId("freshness").getAttribute("data-state", { timeout: 9000 }).catch(() => "no line")}, ${await page.locator('[data-testid^="row-"]').count()} rows, "${await page.getByTestId("freshness").innerText().catch(() => "")}"`); return (await ask("GET", "/v1/board/ever")).body; };
  try {
    await look("live"); await agrees(page, "ever");
    await close(3); await sleep(13_000); const stopped = await look("a shard closed"); expect(stopped.state).toBe("stopped"); await expect(page.getByTestId("freshness")).toHaveAttribute("data-state", "stopped"); await agrees(page, "ever");
    for (const p of ["/sheets", "/sheets/day/2026-12-31", "/?title=hw-0001", "/counting"]) { await page.goto(p); await sleep(2500); const t = (await page.locator("main").innerText()).match(/Counting has stopped[^\n]*/g); seen.push(`  stopped, ${p}: ${t}`); expect.soft(t, p).not.toBeNull(); }
    await open(3); await until(60_000, "live", async () => (await ask("GET", "/v1/board/ever?limit=1")).body?.state === "live"); await look("open again"); await expect(page.getByTestId("freshness")).toHaveAttribute("data-state", "live", { timeout: 5000 });
    await freeze("redis"); await look("Redis frozen"); await expect(page.getByTestId("freshness")).toHaveAttribute("data-state", "offline"); expect(await page.locator('[data-testid^="row-"]').count()).toBe(0);
    for (const p of ["/sheets", "/sheets/day/2026-12-31", "/?title=hw-0001", "/counting", "/?wall=1"]) { await page.goto(p); await sleep(4000); seen.push(`  Redis frozen, ${p}: ${(await page.locator("main").innerText()).replace(/\s+/g, " ").slice(0, 260)}`); }
    await page.goto("/?window=ever"); await thaw("redis"); seen.push(`  and live ${await shows(page, "live", 15)} s after it was thawed`);
    await kill("loan-ingest"); await look("loan-ingest away"); await start("loan-ingest");
    await kill("desks"); await page.goto("/desks"); await sleep(4000); seen.push(`  the desks away: ${(await page.locator("main").innerText()).replace(/\s+/g, " ").slice(0, 300)}`); await start("desks");
    await kill("gateway"); await sleep(500); seen.push(`  the gateway away: page ${await page.goto("/").then(() => "came", () => "no page")}`); await start("gateway");
  } finally { await open(3); await thaw("redis").catch(() => {}); for (const s of ["loan-ingest", "desks", "gateway"]) await start(s); console.log(seen.map((s) => `    ${s}`).join("\n")); }
});

test("addresses that lead nowhere", async ({ page }) => {
  const errors: string[] = []; page.on("pageerror", (e) => errors.push(e.message)); page.on("console", (m) => { if (m.type() === "error" && !/status of 4\d\d/.test(m.text())) errors.push(m.text()); });
  for (const p of ["/?title=nobody-lent-this", "/?title=%3Cscript%3Ealert(1)%3C%2Fscript%3E", "/?title=", `/?title=${"a".repeat(65)}`, "/?title=a%2Fb", "/?window=bogus", "/?window=today&window=ever", "/?wall=2", "/sheets/day/2020-01-01", "/sheets/day/2026-13-45", "/sheets/week/2026-01", "/sheets/hour/2026-12-31T13", "/sheets/month/2026-12/csv", "/sheets/day/%2e%2e", "/nothing/here", "/index.html", "/assets/none.js", "/favicon.ico", "/desks/", "/counting/x", "/SHEETS"]) {
    const a = await page.goto(p).catch((e) => e.message); await sleep(1500);
    console.log(`    ${p.slice(0, 60)}: ${typeof a === "string" ? a : a?.status()} ${(await page.locator("body").innerText()).replace(/\s+/g, " ").replace(/^.*?Lent|^Skip to the screen Dueslip Board Sheets Counting room The desks local /, "").slice(0, 170)}`);
    const panel = page.getByTestId("title-panel"); if (await panel.count()) console.log(`        panel: ${(await panel.innerText()).replace(/\s+/g, " ").slice(0, 220)}`);
  }
  expect(errors).toEqual([]);
});

test("the sheets and a title say what the API says, and the desks' buttons keep their word", async ({ page }) => {
  for (const s of (await ask("GET", "/v1/sheets")).body.sheets.filter((_: any, i: number) => i % 5 === 0)) {
    await page.goto(`/sheets/${s.kind}/${s.id}`); await expect(page.getByTestId("sheet")).toHaveAttribute("data-loans", String(s.loans), { timeout: 8000 });
    const b = (await ask("GET", `/v1/sheets/${s.kind}/${s.id}`)).body, rows = await page.locator('[data-testid^="sheet-row-"]').evaluateAll((all) => all.map((r) => `${(r as HTMLElement).dataset.rank} ${(r as HTMLElement).dataset.loans}`));
    expect(rows).toEqual(b.titles.map((t: any) => `${t.rank} ${t.loans}`)); await expect(page.getByTestId("sheet-status")).toContainText(/open until \d+ \w+/i);
  }
  await page.goto("/desks"); await page.getByTestId("lend-rate").fill("120"); await page.getByTestId("lend-start").click();
  await expect.poll(async () => (await ask("GET", "/api/demo/desks")).body.lending.loansPerSecond).toBe(120);
  for (const bad of ["-5", "2001", "1.5", "", "abc", "1e3"]) { await page.getByTestId("lend-rate").fill(bad).catch(() => {}); await page.getByTestId("lend-start").click({ timeout: 1000 }).catch(() => {}); await sleep(600); console.log(`    rate "${bad}": lends ${(await ask("GET", "/api/demo/desks")).body.lending.loansPerSecond}; ${(await page.locator("main").innerText()).match(/[^\n]*(whole number|between|from 0|at most|must|2,000)[^\n]*/gi)?.slice(0, 2)}`); }
  await page.getByTestId("lend-stop").click(); await expect.poll(async () => (await ask("GET", "/api/demo/desks")).body.lending.loansPerSecond).toBe(0);
  await page.getByTestId("compare").click(); await expect(page.getByTestId("comparison")).toHaveAttribute("data-status", "done", { timeout: 60_000 }); console.log(`    ${(await page.getByTestId("comparison").innerText()).replace(/\s+/g, " ").slice(0, 400)}`);
});
void Books; void ({} as BrowserContext);
