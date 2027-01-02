// Independent QA, run 2: around "followed again elsewhere". Does somebody unfollowed here ever flash up, and is nobody kept hidden? Not a journey.
//   node exploratory/ind-feed-around.ts [rounds=3]
import { photo } from "../support/files.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, sleep, tab, type Window } from "./ind-page.ts";
const small = await photo("ind-feed", { seed: 174, width: 600, height: 400 });
await main({ ana: ["ben", "dan", "the-gallery"] }, async (scene) => chrome(async (browser) => {
  const { ana } = scene.people; const c = await context(browser);
  // What the page shows, written down by the page itself at every change.
  await c.addInitScript(() => { const log: [number, boolean][] = ((window as any).dans = []); const look = () => { const who = (window as any).whom ?? "dan"; const now = [...document.querySelectorAll(`[data-testid="feed"] [data-author="${who}"]`)].length > 0; if (!log.length || log.at(-1)![1] !== now) log.push([Date.now(), now]); }; new MutationObserver(look).observe(document, { childList: true, subtree: true }); });
  const has = async (w: Window, who: string) => (await w.posts()).some((p) => p.author === who);
  await scene.has("ben", small, Array.from({ length: 8 }, (_, i) => `B${i}`)); await scene.has("dan", small, ["D1", "D2"]); await scene.has("the-gallery", small, ["G1"]);
  for (let round = 1; round <= Number(process.argv[2] ?? 3); round++) for (const who of ["dan", "the-gallery"]) {
    await ana.json("PUT", `/api/people/${who}/follow`); await sleep(4000); await scene.has(who as any, small, [`${who} ${round}`]);
    const w = await tab(c, "ana", `/people/${who}`); await w.by("unfollow").waitFor(); await w.by("unfollow").click(); await w.by("follow").waitFor(); await w.go("/"); await w.page.evaluate((x) => { (window as any).whom = x; (window as any).dans.length = 0; }, who);
    await sleep(6000); check(!(await has(w, who)), `${round} ${who}: unfollowed here, not shown`);
    // followed and unfollowed again elsewhere within a moment, and a bit apart
    for (const gap of [0, 700, 2500]) { await ana.json("PUT", `/api/people/${who}/follow`); await sleep(gap); await ana.json("DELETE", `/api/people/${who}/follow`); await sleep(9000); check(!(await has(w, who)), `${round} ${who}: followed and, ${gap} ms later, unfollowed elsewhere: not shown in the end`); }
    const log = await w.page.evaluate(() => (window as any).dans as [number, boolean][]); const times = log.flatMap(([t, on], i) => (on ? [`${((log[i + 1]?.[0] ?? Date.now()) - t) / 1000} s`] : [])); console.log(`      shown in between: ${times.join(", ") || "never"}`);
    // scrolled down when it happens
    await w.scrollOn(); await sleep(1500); const y = await w.page.evaluate(() => scrollY); await ana.json("PUT", `/api/people/${who}/follow`); await sleep(9000); const moved = Math.abs((await w.page.evaluate(() => scrollY)) - y); check(moved < 2 && (await w.seen("feed-changed").count()) > 0, `${round} ${who}: followed again elsewhere while she reads further down: nothing moves, and the page says it`, `moved ${moved}, notice ${await w.seen("feed-changed").count()}`);
    await w.pressNews(); await within(10, "shown", async () => has(w, who)).then(() => check(true, `${round} ${who}: and after the press they are there`), async (e) => check(false, `${round} ${who}: ${e.message}`, `partial on the page ${await w.seen("feed-partial").count()}, notice ${await w.seen("feed-changed").count()}; API: ${JSON.stringify(await ana.json("GET", "/api/feed").then((f: any) => [f.partial, f.missing, f.revision, f.items.filter((p: any) => p.authorId === who).length]))}; page revision ${await w.by("feed").getAttribute("data-revision")}`));
    // unfollowed here again right after: gone at once and for good
    await w.page.locator(`[data-author="${who}"] a[href="/people/${who}"]`).first().click(); await w.by("unfollow").click(); await w.by("follow").waitFor(); await w.page.evaluate(() => { (window as any).dans.length = 0; }); await w.go("/"); await sleep(9000); const after = await w.page.evaluate(() => (window as any).dans as [number, boolean][]); check(!after.some(([, on]) => on), `${round} ${who}: unfollowed here again: not for a moment`, JSON.stringify(after)); await w.page.close();
  }
  // Nobody else is followed: everything there is was hidden
  await ana.json("DELETE", "/api/people/ben/follow"); await ana.json("DELETE", "/api/people/the-gallery/follow"); await ana.json("PUT", "/api/people/dan/follow"); await sleep(4000);
  const w = await tab(c, "ana", "/people/dan"); await w.by("unfollow").click(); await w.by("follow").waitFor(); await w.go("/"); await within(12, "empty", async () => (await w.seen("feed-empty").count()) > 0); await ana.json("PUT", "/api/people/dan/follow"); await within(15, "Dan", async () => has(w, "dan")).then(() => check(true, "only Dan is followed: back on the empty page by himself"), (e) => check(false, e.message, (e as any) && "")); 
}));
