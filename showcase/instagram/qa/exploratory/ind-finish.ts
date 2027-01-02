// Independent QA: the last step of an upload meets a short outage while its owner has gone back to the feed. Is the post made, and if not, is anybody told? Not a journey.
//   node exploratory/ind-finish.ts
import { photo, video } from "../support/files.ts";
import { kill, start } from "../support/infra.ts";
import { draftNow } from "../support/posting.ts";
import { draftsWithCaption, postsWithCaption } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, sleep, tab } from "./ind-page.ts";

const small = await photo("ind-upload", { seed: 172 });
await main({ ana: ["ben"], ben: ["cleo"] }, async (scene) => chrome(async (browser) => {
  const { ben } = scene.people;
  /** What of it a person on the feed can read: anything about an upload. */
  for (const [n, what] of [[1, "one answer of 503"], [2, "one answer of 503"], [3, "no answer, once"], [4, "post-service killed and started at once"], [5, "post-service killed and started at once"]] as const) {
    const w = await tab(await context(browser), "ben", "/new"); const caption = scene.caption(`${n}: finishing meets ${what}`); let asked = 0, back = Promise.resolve();
    await w.page.route("**/finish", async (r) => {
      if (++asked > 1) return r.continue();
      await sleep(600); // he has gone back to the feed by then
      if (what === "one answer of 503") return r.fulfill({ status: 503, contentType: "application/problem+json", headers: { "Retry-After": "1" }, body: JSON.stringify({ status: 503, code: "busy", detail: "Too much at once. Try again shortly." }) });
      if (what === "no answer, once") return r.abort();
      await kill("post-service"); back = start("post-service"); await r.continue();
    });
    await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await w.page.waitForURL("**/drafts"); await w.go("/"); 
    await within(20, "finish was asked", () => asked > 0); await back; await sleep(20_000);
    const text = (await w.page.locator("body").innerText()).replace(/\s+/g, " "); const told = /isn't posted|stopped|didn't answer|try again|not finished/i.test(text.replaceAll(caption, ""));
    const d = (await draftsWithCaption(caption) as any[])[0]; const status = (await draftNow(ben, d.id)).status; const posts = (await postsWithCaption(caption)).length;
    check(posts === 1 || told, `${n}: ${what}: 20 s later it is posted, or the feed says that it isn't`, `draft ${d.id} is ${status}, ${posts} posts, asked to finish ${asked} times, a word on the feed: ${told}`);
    await w.shot(`finish-${n}-feed`);
    if (posts === 0) { await w.go("/drafts"); await sleep(1500); console.log(`      under My drafts: ${(await w.draft(d.id).innerText()).replace(/\s+/g, " ")}`); await w.shot(`finish-${n}-drafts`); await w.by("try-again").first().click().catch(() => {}); await within(20, "posted", async () => (await postsWithCaption(caption)).length === 1).then(() => console.log("      posted after Try again"), (e) => check(false, e.message)); }
    await w.page.context().close();
  }
  // A part that storage refuses for good while he is on the feed.
  const film = await video("ind-two-parts", 20, 9, { size: "1920x1080", crf: 8 });
  const w = await tab(await context(browser), "ben", "/new"); const caption = scene.caption("6: the door is away for 30 s"); await w.choose(film.path); await w.by("new-caption").fill(caption);
  await kill("edge"); await w.by("new-post").click(); await w.page.waitForURL("**/drafts"); await w.go("/"); await sleep(30_000); await start("edge"); await sleep(25_000);
  const text = (await w.page.locator("body").innerText()).replace(/\s+/g, " "); const told = /isn't posted|stopped|isn't answering|try again|not finished/i.test(text.replaceAll(caption, "")); const posts = (await postsWithCaption(caption)).length;
  check(posts === 1 || told, "6: the door away for 30 s: 25 s after it is back it is posted, or the feed says that it isn't", `${posts} posts, a word on the feed: ${told}`); await w.go("/drafts"); await sleep(1500); console.log(`      under My drafts: ${(await w.reads()).slice(0, 260)}`);
}), ["post-service", "edge"]);
