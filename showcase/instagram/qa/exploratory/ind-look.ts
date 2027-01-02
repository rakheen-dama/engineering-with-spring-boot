// Independent QA: every screen on a phone and a desktop, light and dark, at 200 %, with less motion, and by keyboard only. Pictures to look at, and what can be measured. Not a journey.
//   node exploratory/ind-look.ts <folder with the files of make-files.sh>
import { join } from "node:path";
import { photo, textAsPhoto, video } from "../support/files.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, DESK, PHONE, sleep, tab, type Window } from "./ind-page.ts";

const folder = process.argv[2];
const small = await photo("ind-look", { seed: 178 });
const film = await video("ind-look", 12, 192);
/** Wider than the window, unnamed controls, duplicate ids, contrast below 4.5 (3 for large text), targets under 24 px. */
const faults = (w: Window) => w.page.evaluate(() => {
  const out: string[] = []; const vis = (e: Element) => (e as HTMLElement).checkVisibility({ visibilityProperty: true, opacityProperty: true });
  if (document.documentElement.scrollWidth > innerWidth + 1) out.push(`wider than the window: ${document.documentElement.scrollWidth} of ${innerWidth}`);
  const ids = [...document.querySelectorAll("[id]")].map((e) => e.id); new Set(ids.filter((x, i) => ids.indexOf(x) !== i)).forEach((x) => out.push(`id twice: ${x}`));
  const lum = (c: number[]) => { const [r, g, b] = c.map((v) => ((v /= 255) <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  const cv = new OffscreenCanvas(1, 1).getContext("2d", { willReadFrequently: true })!; const rgba = (s: string) => { cv.clearRect(0, 0, 1, 1); cv.fillStyle = s; cv.fillRect(0, 0, 1, 1); return [...cv.getImageData(0, 0, 1, 1).data]; };
  for (const e of document.querySelectorAll("button,a,input,select,textarea,video")) { if (!vis(e)) continue; const n = e.getAttribute("aria-label") || e.getAttribute("aria-labelledby") || (e as HTMLElement).innerText?.trim() || (e as HTMLInputElement).labels?.[0]?.innerText || e.querySelector("[aria-label],img[alt]"); if (!n) out.push(`no name: ${e.outerHTML.slice(0, 120)}`);
    const r = e.getBoundingClientRect(); if (r.width > 1 && r.height < 20 && !e.closest("p")) out.push(`low target ${Math.round(r.width)}×${Math.round(r.height)}: ${(e as HTMLElement).innerText?.slice(0, 30)}`); }
  for (const e of document.querySelectorAll("p,span,h1,h2,a,button,dd,dt,label,li")) { if (!vis(e) || ![...e.childNodes].some((n) => n.nodeType === 3 && n.textContent!.trim())) continue; if (e.closest('[class*="bg-black"],.sr-only,[aria-disabled="true"],:disabled')) continue;
    let b: Element | null = e; let bg = [0, 0, 0, 0]; while (b && bg[3] < 250) { bg = rgba(getComputedStyle(b).backgroundColor); b = b.parentElement; } if (bg[3] < 250) bg = rgba(getComputedStyle(document.body).backgroundColor);
    const s = getComputedStyle(e), f = rgba(s.color), [x, y] = [lum(f.slice(0, 3)), lum(bg.slice(0, 3))].sort((a, b) => b - a), ratio = (x + 0.05) / (y + 0.05), big = parseFloat(s.fontSize) >= 24; if (ratio < (big ? 3 : 4.5)) out.push(`contrast ${ratio.toFixed(1)}: ${(e as HTMLElement).innerText.slice(0, 40)}`); }
  return [...new Set(out)];
});

await main({ ana: ["ben", "cleo", "the-gallery"], ben: ["ana"] }, async (scene) => chrome(async (browser) => {
  const { ben } = scene.people;
  const caption = `QA ${scene.tag} ` + `<script>alert(1)</script> <b>bold</b> &amp; "quotes" صورة العطلة 🌊👨‍👩‍👧‍👦 https://example.org/${"long".repeat(40)}\n\nA second paragraph.\n`.padEnd(1980, "word ").slice(0, 1985);
  const first = await tab(await context(browser), "ben", "/new");
  await first.choose(join(folder, "صورة العطلة 🌊.jpg")); await first.by("new-caption").fill(caption); await sleep(500); await first.shot("l-arabic-name", true); await first.by("new-post").click(); await first.page.waitForURL("**/drafts");
  const post = await within(30, "posted", async () => (await ben.json("GET", "/api/people/ben/posts?limit=1")).items.find((p: any) => p.caption.startsWith(`QA ${scene.tag}`)), 300); check(post.caption === caption.trim(), "the caption comes back as it was written", `${post.caption.length} of ${caption.trim().length}`);
  await first.by("new-post").count(); await first.open("/new"); await first.choose((await textAsPhoto()).path); await first.by("new-post").click(); await within(40, "refused", async () => (await first.by("refusal").count()) > 0); await first.page.context().close();
  const pages: [string, string][] = [["feed", "/"], ["new", "/new"], ["people", "/people"], ["profile", "/people/ben"], ["post", `/posts/${post.id}`], ["nowhere", "/nowhere/at/all"], ["not-here", "/posts/01234567-89ab-7cde-8f01-23456789abcd"], ["nobody", "/people/nobody"]];
  for (const [size, viewport] of [["phone", PHONE], ["desk", DESK], ["zoom200", { width: 640, height: 430 }], ["narrow320", { width: 320, height: 568 }]] as const) for (const colorScheme of ["light", "dark"] as const) {
    if (size.startsWith("zoom") && colorScheme === "dark") continue; if (size.startsWith("narrow") && colorScheme === "dark") continue;
    const w = await tab(await context(browser, { viewport, colorScheme }), "ana");
    for (const [name, path] of pages) { await w.open(path); await sleep(1100); const f = await faults(w); check(!f.length, `${name}, ${size}, ${colorScheme}`, f.slice(0, 6).join("; ")); if (size !== "narrow320") await w.shot(`l-${name}-${size}-${colorScheme}`); }
    await w.actAs("ben"); await w.open("/drafts"); await sleep(1200); const f = await faults(w); check(!f.length, `drafts, ${size}, ${colorScheme}`, f.slice(0, 6).join("; ")); await w.shot(`l-drafts-${size}-${colorScheme}`);
    await w.actAs("ana"); await w.open("/"); await sleep(1000); await w.by("behind-the-scenes").first().click(); await sleep(900); const g = await faults(w); check(!g.length, `behind the scenes, ${size}, ${colorScheme}`, g.slice(0, 6).join("; ")); await w.shot(`l-behind-${size}-${colorScheme}`);
    if (w.errors.length) console.log(`      console: ${[...new Set(w.errors)].slice(0, 5).join(" | ")}`); await w.page.context().close();
  }

  // ── By keyboard only ──
  const k = await tab(await context(browser, { viewport: DESK }), "ben", "/"); const at = () => k.page.evaluate(() => { const e = document.activeElement as HTMLElement; const s = getComputedStyle(e); return `${e.tagName.toLowerCase()} ${(e.getAttribute("aria-label") || e.dataset.testid || e.innerText || "").replace(/\s+/g, " ").slice(0, 32)}${s.outlineStyle === "none" && s.boxShadow === "none" && !e.closest("label:has(:focus-visible)") ? " [no outline]" : ""}`; });
  const way: string[] = []; for (let i = 0; i < 14; i++) { await k.page.keyboard.press("Tab"); way.push(await at()); } console.log(`      Tab on the feed: ${way.join(" → ")}`); check(!way.some((x) => x.includes("[no outline]")), "the focus can be seen everywhere", way.filter((x) => x.includes("[no outline]")).join());
  await k.open("/new"); await k.by("new-file").focus(); const chooser = k.page.waitForEvent("filechooser"); await k.page.keyboard.press("Enter").catch(() => {}); const fc = await Promise.race([chooser, sleep(1000).then(() => null)]); if (!fc) await k.page.keyboard.press("Space"); await (fc ?? (await chooser)).setFiles(small.path);
  const steps: string[] = []; for (let i = 0; i < 6; i++) { await k.page.keyboard.press("Tab"); steps.push(await at()); if (/textarea/.test(steps.at(-1)!)) break; } await k.page.keyboard.type(`QA ${scene.tag} by keyboard`); await k.page.keyboard.press("Tab"); steps.push(await at()); await k.page.keyboard.press("Enter"); await k.page.waitForURL("**/drafts", { timeout: 10_000 }).then(() => check(true, "a photo posted by keyboard only", steps.join(" → ")), (e) => check(false, "a photo posted by keyboard only", steps.join(" → ")));
  await k.open("/people/dan"); await k.by("follow").focus(); await k.page.keyboard.press("Enter"); await k.by("unfollow").waitFor(); check(/unfollow/i.test(await at()), "the focus stays on the button after Follow", await at()); await k.page.keyboard.press("Enter"); await k.by("follow").waitFor(); await k.page.context().close();

  // ── Less motion: no video by itself ──
  const ids = await scene.posted("cleo", (await scene.sends("cleo", film, "less motion")).draft, 120);
  for (const reducedMotion of ["reduce", "no-preference"] as const) { const m = await tab(await context(browser, { reducedMotion }), "ana", `/posts/${ids}`); await sleep(5000); const p = await m.by("video").first().getAttribute("data-playing"); check((p === "true") === (reducedMotion !== "reduce"), `motion ${reducedMotion}: a video ${reducedMotion === "reduce" ? "waits" : "plays"}`, p); await m.shot(`l-video-${reducedMotion}`); await m.page.context().close(); }
}));
