// Independent QA, run 2: around the repeated "finish" and the notice "An upload has stopped". Not a journey.
//   node exploratory/ind-finish-around.ts [only these letters …]
import { fortyMegabytes, photo, video } from "../support/files.ts";
import { kill, start } from "../support/infra.ts";
import { draftNow } from "../support/posting.ts";
import { draftsWithCaption, postsWithCaption } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, holdParts, sleep, tab, type Window } from "./ind-page.ts";

const only = process.argv.slice(2);
const small = await photo("ind-upload", { seed: 172 }); const big = await fortyMegabytes("ind-forty", 173);
/** Everything a window ever said in "unfinished-uploads", with the time. */
async function watch(w: Window) {
  const seen: string[] = []; let on = true; const from = Date.now();
  const loop = (async () => { while (on) { const n = await w.seen("unfinished-uploads").count().catch(() => 0); if (n) seen.push(`${((Date.now() - from) / 1000).toFixed(1)} s: ${await w.seen("unfinished-uploads").getAttribute("data-count").catch(() => "?")}`); await sleep(200); } })();
  return { seen, stop: async () => { on = false; await loop; return seen; } };
}
await main({ ana: ["ben"], ben: ["cleo"] }, async (scene) => chrome(async (browser) => {
  const { ben } = scene.people;
  const step = async (n: string, what: string, work: (caption: string) => Promise<void>) => { if (only.length && !only.includes(n)) return; console.log(`── ${n} ${what} (${new Date().toISOString().slice(11, 19)})`); await work(scene.caption(`${n} ${what}`)).catch((e) => void check(false, `${n}: ${what}`, e.message.split("\n").slice(0, 3).join(" | "))); };
  const post = async (w: Window, path: string, caption: string) => { await w.open("/new"); await w.choose(path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await w.page.waitForURL("**/drafts"); return within(5, "a draft", async () => ((await draftsWithCaption(caption)) as any[])[0]?.id as string); };
  const once = async (caption: string, n = 1) => { await sleep(5000); const p = (await postsWithCaption(caption)).length, d = (await draftsWithCaption(caption)).length; check(p === n && d === 1, `${n} post, one draft`, `${p} and ${d}`); };

  for (const hidden of [false, true]) await step(hidden ? "B" : "A", `post-service away for 75 s while finish is asked${hidden ? ", the tab behind another" : ""}`, async (caption) => {
    const c = await context(browser); const w = await tab(c, "ben", "/new"); const asked: number[] = [];
    await w.page.route("**/finish", async (r) => { if (!asked.length) await kill("post-service"); asked.push(Date.now()); await r.continue().catch(() => {}); });
    await post(w, small.path, caption); await within(20, "asked", () => asked.length > 0); const gone = Date.now(); if (!hidden) await sleep(5000); const says = await w.reads(); await w.go("/"); let front; if (hidden) { front = await c.newPage(); await front.goto("about:blank"); await front.bringToFront(); }
    await sleep(75_000 - (Date.now() - gone)); await start("post-service"); const back = Date.now();
    await within(60, "posted by itself", async () => (await postsWithCaption(caption).catch(() => [])).length === 1, 300).then(() => check(true, `posted by itself ${((Date.now() - back) / 1000).toFixed(1)} s after the start`, `asked ${asked.length} times, after ${asked.map((t) => ((t - asked[0]) / 1000).toFixed(0)).join(", ")} s`), (e) => check(false, e.message, asked.length));
    if (!hidden) check(/Keep this page open/.test(says), "My drafts said meanwhile that it keeps asking", says.slice(0, 200)); await once(caption); await c.close();
  });
  await step("C", "the page is closed while finish gets no answer, and opened again", async (caption) => {
    const c = await context(browser); const w = await tab(c, "ben", "/new"); let n = 0; await w.page.route("**/finish", (r) => { n++; return r.fulfill({ status: 503, contentType: "application/problem+json", body: '{"status":503,"code":"busy","detail":"x"}' }); });
    const id = await post(w, small.path, caption); await within(15, "asked twice", () => n >= 2); await w.page.close({ runBeforeUnload: false }); const again = await c.newPage(); const x = Object.assign(new (w.constructor as any)(again), {}) as Window; await x.open("/"); const at = Date.now();
    await within(15, "the feed says it", async () => (await x.seen("unfinished-uploads").count()) > 0, 100).then(() => check(true, `the feed says it ${((Date.now() - at) / 1000).toFixed(1)} s after it is opened`), (e) => check(false, e.message)); await x.shot("c-feed");
    const other = await tab(await context(browser), "ana", "/"); await sleep(3000); check(!(await other.seen("unfinished-uploads").count()), "Ana isn't told about Ben's upload");
    await x.actAs("ana"); await x.go("/"); await sleep(3000); check(!(await x.seen("unfinished-uploads").count()), "nor is she in Ben's browser"); await x.actAs("ben"); await x.go("/"); await within(15, "Ben again", async () => (await x.seen("unfinished-uploads").count()) > 0); check(true, "Ben is told again");
    await x.seen("unfinished-uploads").locator("a").click(); await x.goOnWith(id, small); await within(30, "posted", async () => (await postsWithCaption(caption)).length === 1); await x.go("/"); await sleep(1500); check(!(await x.seen("unfinished-uploads").count()), "and the notice is gone once it is posted"); await once(caption); await c.close(); await other.page.context().close();
  });
  await step("D", "discarded elsewhere while it keeps asking", async (caption) => {
    const c = await context(browser); const w = await tab(c, "ben", "/new"); let n = 0, away = true; await w.page.route("**/finish", (r) => { n++; return away ? r.fulfill({ status: 503, contentType: "application/problem+json", body: '{"status":503,"code":"busy","detail":"x"}' }) : r.continue(); });
    const id = await post(w, small.path, caption); await within(15, "asked twice", () => n >= 2); await ben.json("DELETE", `/api/drafts/${id}`); away = false; await sleep(10_000); check((await w.draft(id).count()) === 0, "it is off My drafts"); const m = n; await sleep(10_000); check(n === m, "and it asks no more", `${m}, ${n}`); await w.go("/"); await sleep(1500); check(!(await w.seen("unfinished-uploads").count()), "no notice"); await once(caption, 0); await c.close();
  });
  await step("E", "two tabs: one keeps asking, the other goes on with the file", async (caption) => {
    const c = await context(browser); const w = await tab(c, "ben", "/new"), x = await tab(c, "ben", "/"); const said = await watch(x); let n = 0; await w.page.route("**/finish", (r) => { n++; return n < 5 ? r.fulfill({ status: 503, contentType: "application/problem+json", body: '{"status":503,"code":"busy","detail":"x"}' }) : r.continue(); });
    const id = await post(w, small.path, caption); await within(15, "asked twice", () => n >= 2); check((await said.stop()).length === 0, "the other tab raises no alarm", said.seen.slice(0, 3).join("; ")); await x.go("/drafts"); await x.draft(id).waitFor(); await x.goOnWith(id, small); await within(30, "posted", async () => (await postsWithCaption(caption)).length === 1); await sleep(3000); check((await w.status(id)) === "posted" && (await w.seen("still-asking").count()) + (await w.seen("upload-stopped").count()) === 0, "the first tab says Posted, and nothing else", (await w.draft(id).innerText()).replace(/\s+/g, " ")); await sleep(15_000); await once(caption); await c.close();
  });
  await step("F", "nothing wrong: uploads that go well, seen from four places", async (caption) => {
    const c = await context(browser); const w = await tab(c, "ben", "/new"), x = await tab(c, "ben", "/"), y = await tab(await context(browser), "ben", "/"); const all = await Promise.all([w, x, y].map(watch));
    for (let i = 0; i < 4; i++) { const one = `${caption} ${i}`; await post(w, i % 2 ? big.path : small.path, one); await w.go(i % 2 ? "/" : "/people"); if (i === 2) await w.page.reload(); await within(60, "posted", async () => (await postsWithCaption(one)).length === 1).catch(async (e) => { if (i !== 2) throw e; }); await x.page.reload(); await sleep(1500); }
    const seen = await Promise.all(all.map((a) => a.stop())); console.log(`      (the third was reloaded at once)`); seen.forEach((s, i) => console.log(`      window ${i + 1}: ${s.length ? `${s[0]} … ${s.at(-1)}` : "no notice"}`)); for (let i = 0; i < 4; i++) console.log(`      ${i}: ${(await postsWithCaption(`${caption} ${i}`)).length} post`); await c.close(); await y.page.context().close();
  });
  await step("G", "a slow line: parts take over three minutes, looked at from another browser", async (caption) => {
    const c = await context(browser); const w = await tab(c, "ben", "/new"); const cdp = await c.newCDPSession(w.page); await cdp.send("Network.enable"); await cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 50, downloadThroughput: -1, uploadThroughput: 60_000 });
    const phone = await tab(await context(browser), "ben", "/"); const film = await video("ind-two-parts", 20, 9, { size: "1920x1080", crf: 8 }); const id = await post(w, film.path, caption); const from = Date.now(); let first = 0; await phone.page.reload(); // hears of it now
    await within(262, "looked", async () => { if (!first && (await phone.seen("unfinished-uploads").count())) { first = Date.now(); console.log(`      the other browser says "${(await phone.seen("unfinished-uploads").innerText()).replace(/\s+/g, " ")}" after ${((first - from) / 1000).toFixed(0)} s; the sending page: ${(await w.draft(id).innerText()).replace(/\s+/g, " ")}`); await phone.shot("g-phone"); await w.shot("g-sending"); } return first > 0 || Date.now() - from > 250_000; }, 1000);
    const d: any = await draftNow(ben, id); check(!first, "no alarm while it is being sent", `${d.status}, parts stored ${d.upload?.stored}`); await w.by("discard").first().click(); await sleep(700); await w.by("discard").first().click(); await sleep(1000); await c.close(); await phone.page.context().close();
  });
}), ["post-service"]);
