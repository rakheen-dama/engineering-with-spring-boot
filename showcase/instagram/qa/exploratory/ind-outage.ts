// Independent QA: each part goes away for about 15 s while Ana reads her feed, Ben looks at his drafts with a video being made, and Ben presses Post. What do the pages say, and do
// they recover without being touched? Not a journey.
//   node exploratory/ind-outage.ts [only these services …]
import { everyServiceIsReady } from "../support/api.ts";
import { photo, video } from "../support/files.ts";
import { kill, start } from "../support/infra.ts";
import { draftNow, wholeFeed } from "../support/posting.ts";
import { draftsWithCaption, postsWithCaption } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, DESK, sleep, tab, type Window } from "./ind-page.ts";

const ALL = ["gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service", "storage-events", "edge", "rustfs", "temporal", "dynamodb", "sqs", "redis-1"];
const chosen = process.argv.slice(2).length ? process.argv.slice(2) : ALL;
const small = await photo("ind-outage", { seed: 176, width: 900, height: 600 });
const film = await video("ind-outage", 30, 177);
const short = (s: string) => s.replace(/QA \w+ /g, "").slice(0, 330);

await main({ ana: ["ben", "cleo", "the-gallery"] }, async (scene) => chrome(async (browser) => {
  const { ana, ben } = scene.people;
  const c = await context(browser), d = await context(browser, { viewport: DESK });
  const reading = await tab(c, "ana", "/"), drafts = await tab(d, "ben", "/drafts"), posting = await tab(d, "ben", "/new"), people = await tab(c, "ana", "/people");
  for (const service of chosen) {
    console.log(`── ${service} (${new Date().toISOString()})`);
    try {
      const v = await scene.sends("ben", film, `film when ${service} went`); await drafts.page.bringToFront(); await drafts.open("/drafts"); await drafts.draft(v.draft).waitFor();
      await within(40, "being made", async () => ["processing", "posted"].includes((await draftNow(ben, v.draft)).status), 200);
      const caption = scene.caption(`pressed without ${service}`); await posting.open("/new"); await posting.choose(small.path); await posting.by("new-caption").fill(caption);
      await reading.open("/"); await within(10, "posts", async () => (await reading.posts()).length > 3);
      await kill(service); const gone = Date.now(); const say = async (w: Window, what: string) => console.log(`   ${((Date.now() - gone) / 1000).toFixed(0).padStart(3)} s ${what}: ${short(await w.reads().catch(() => "(no page)"))}`);
      await posting.by("new-post").click(); if (service === "gateway") await people.go("/people").catch(() => {}); else await people.open("/people").catch(() => console.log("       the page itself can't be loaded")); await sleep(5000);
      await say(drafts, "My drafts"); await say(posting, "after Post"); await say(people, "People"); await sleep(7000);
      const notices = await reading.page.locator('[data-testid="not-answering"],[data-testid="feed-partial"]').allInnerTexts(); console.log(`    ${((Date.now() - gone) / 1000).toFixed(0)} s Ana's feed: ${(await reading.posts()).length} posts, says: ${notices.join(" / ").replace(/\s+/g, " ") || "nothing"}`);
      await reading.shot(`o-${service}-feed`); await drafts.shot(`o-${service}-drafts`); await posting.shot(`o-${service}-post`); await say(posting, "after Post"); await say(drafts, "My drafts");
      await start(service); const back = Date.now();
      const since = () => `${((Date.now() - back) / 1000).toFixed(1)} s after its start`;
      await within(60, "calm", async () => !(await reading.page.locator('[data-testid="not-answering"],[data-testid="feed-partial"]').count()), 300).then(() => check(true, `${service}: Ana's feed is calm again`, since()), (e) => check(false, `${service}: ${e.message}`));
      await within(150, "the film", async () => (await draftNow(ben, v.draft).catch(() => ({ status: "" }))).status === "posted", 500).then(() => check(true, `${service}: the film is posted`, since()), (e) => check(false, `${service}: ${e.message}`));
      const arrived = await within(20, "the post", async () => (await postsWithCaption(caption)).length === 1, 400).then(() => true, () => false);
      if (!arrived) {
        console.log(`   the photo isn't posted by itself ${since()}; the page says: ${short(await posting.reads())}`); await posting.shot(`o-${service}-still`);
        for (const id of ["try-again", "new-post"]) if (await posting.seen(id).count()) { await posting.seen(id).first().click(); console.log(`   pressed ${id}`); break; }
      }
      await within(60, "the photo", async () => (await postsWithCaption(caption)).length === 1, 400).then(() => check(true, `${service}: the photo is posted${arrived ? "" : " after one press"}`, since()), (e) => check(false, `${service}: ${e.message}`));
      await sleep(5000); check((await postsWithCaption(caption)).length === 1 && (await draftsWithCaption(caption)).length === 1, `${service}: once`, `${(await postsWithCaption(caption)).length} posts, ${(await draftsWithCaption(caption)).length} drafts`);
      await within(45, "both are in Ana's feed", async () => { const f = (await wholeFeed(ana)).map((p) => p.caption); return f.includes(caption) && f.includes(scene.caption(`film when ${service} went`)); }, 500).then(() => check(true, `${service}: both are in Ana's feed`, since()), (e) => check(false, `${service}: ${e.message}`));
      await reading.shows(Date.now() + 15_000, "both on her page", (p) => [caption, scene.caption(`film when ${service} went`)].every((t) => p.some((x) => x.caption === t))).then(() => check(true, `${service}: and on her page, untouched but for the notice`), (e) => check(false, `${service}: ${(e as Error).message.slice(0, 200)}`));
      await within(20, "People is right again", async () => !(await people.seen("people-away").count()) && (await people.page.locator('[data-testid^="person-"]').count()) === 4 && !/Not available/.test(await people.reads()), 300).then(() => check(true, `${service}: People too`), async (e) => check(false, `${service}: ${e.message}`, short(await people.reads().catch(() => "no page"))));
      console.log(`   Ana's feed partial/away at the end: ${await reading.seen("feed-partial").count()}/${await reading.seen("not-answering").count()}; her pictures that are broken: ${await reading.page.evaluate(() => [...document.images].filter((i) => i.complete && !i.naturalWidth && i.getBoundingClientRect().top < innerHeight * 2).length)}`);
    } catch (e) {
      check(false, `${service}: the scene`, (e as Error).message.slice(0, 300));
      await start(service).catch(() => {});
    }
    await within(90, "everything is ready", everyServiceIsReady, 500).catch((e) => check(false, `${service}: ${e.message}`));
    await sleep(3000);
  }
}), chosen);
