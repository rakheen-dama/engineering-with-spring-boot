// Independent QA: Ana unfollows Dan in one window and follows him again in another (her phone, say). Does the first window show his posts again, without being loaded again? Not a journey.
//   node exploratory/ind-two-tabs.ts [rounds=3]
import { photo } from "../support/files.ts";
import { wholeFeed } from "../support/posting.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, sleep, tab, type Window } from "./ind-page.ts";
const small = await photo("ind-feed", { seed: 174, width: 600, height: 400 });
await main({ ana: ["ben", "dan"] }, async (scene) => chrome(async (browser) => {
  const { ana } = scene.people;
  const dans = async (w: Window) => (await w.posts()).filter((p) => p.author === "dan").length;
  for (let round = 1; round <= Number(process.argv[2] ?? 3); round++) {
    await scene.has("dan", small, [`round ${round}, before`]);
    const one = await tab(await context(browser), "ana", "/people/dan"), two = await tab(await context(browser), "ana", "/people/dan");
    await one.by("unfollow").click(); await one.by("follow").waitFor(); await one.go("/"); await sleep(6000); check((await dans(one)) === 0, `round ${round}: unfollowed: none of Dan's in the first window`);
    await two.page.reload(); await two.by("follow").click(); await two.by("unfollow").waitFor(); await two.go("/"); await within(15, "the second window has Dan's", async () => (await dans(two)) > 0);
    await sleep(20_000); await one.pressNews(); await sleep(1500); const revision = await one.by("feed").getAttribute("data-revision"), now = (await ana.json("GET", "/api/feed?limit=1")).revision;
    check((await dans(one)) > 0, `round ${round}: 20 s later the first window has them too`, `${await dans(one)} of Dan's; the page has revision ${revision}, the API ${now}`);
    const sent = await scene.sends("dan", small, `round ${round}, a new one`); await scene.posted("dan", sent.draft, 30); await sleep(8000);
    check((await one.seen("new-posts").count()) > 0, `round ${round}: and says that Dan has posted`, `the second window says: ${await two.seen("new-posts").count() ? await two.seen("new-posts").innerText() : "nothing"}`);
    await one.scrollToTheEnd(60); const all = (await wholeFeed(ana)).length, shown = (await one.posts()).length; console.log(`      the first window ends with "${(await one.by("feed-end").innerText())}" after ${shown} posts; the API has ${all}`); if (round === 1) await one.shot("two-tabs-first");
    await one.page.context().close(); await two.page.context().close();
  }
}));
