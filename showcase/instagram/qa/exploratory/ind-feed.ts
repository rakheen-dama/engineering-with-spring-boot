// Independent QA: a wrong feed. Following in two tabs, a long feed while others post, several files finishing together, a popular account followed and unfollowed, on the real page.
//   node exploratory/ind-feed.ts [only these numbers …]
import { photo, video } from "../support/files.ts";
import { wholeFeed } from "../support/posting.ts";
import { storedFeed } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main, same } from "./lib.ts";
import { chrome, context, sleep, tab, type Window } from "./ind-page.ts";

const only = process.argv.slice(2);
const small = await photo("ind-feed", { seed: 174, width: 600, height: 400 });
const film = await video("ind-feed", 12, 175);

await main({ ana: ["ben", "cleo"] }, async (scene) => chrome(async (browser) => {
  const { ana, dan } = scene.people;
  const step = async (n: string, what: string, work: () => Promise<void>) => {
    if (only.length && !only.includes(n)) return;
    console.log(`── ${n} ${what}`);
    await work().catch((e) => void check(false, `${n}: ${what}`, e.message.split("\n").slice(0, 3).join(" | ")));
  };
  const c = await context(browser);
  const press = async (w: Window, id: string) => { await w.by(id).first().click(); };
  const authors = async (w: Window) => [...new Set((await w.posts()).map((p) => p.author))].sort().join();
  const scroll = async (w: Window) => { await w.scrollToTheEnd(60); return (await w.posts()).map((p) => p.id); };
  /** What the page shows, down to its end, is what the API says. */
  const right = async (w: Window, what: string) => {
    const shown = await scroll(w); const api = (await wholeFeed(ana)).map((p) => p.id);
    check(same(shown, api), `${what}: the page shows what the API says`, `${shown.length} on the page, ${api.length} in the API, missing ${api.filter((i) => !shown.includes(i)).length}, too many ${shown.filter((i) => !api.includes(i)).length}, twice ${shown.length - new Set(shown).size}`);
  };
  await scene.has("dan", small, Array.from({ length: 12 }, (_, i) => `Dan's ${i + 1}`));
  await scene.has("cleo", small, Array.from({ length: 24 }, (_, i) => `Cleo's ${i + 1}`));

  await step("1", "unfollowed in one tab, followed again in another (or on the phone)", async () => {
    await ana.json("PUT", "/api/people/dan/follow"); const one = await tab(c, "ana", "/people/dan"); const two = await tab(await context(browser), "ana", "/people/dan");
    await one.by("unfollow").waitFor(); await press(one, "unfollow"); await one.by("follow").waitFor(); await one.go("/"); await within(15, "without Dan", async () => !(await authors(one)).includes("dan") && (await one.posts()).length > 0);
    await two.page.reload(); await two.by("follow").waitFor(); await press(two, "follow"); await two.by("unfollow").waitFor(); await two.go("/");
    await within(15, "the other tab has Dan", async () => (await two.shows(Date.now() + 15_000, "Dan", (p) => p.some((x) => x.author === "dan")), true));
    for (const s of [10, 30]) { await sleep(s === 10 ? 10_000 : 20_000); await one.pressNews(); await sleep(800); check((await authors(one)).includes("dan"), `${s} s later the first tab has Dan's posts again`, `it shows ${await authors(one)}, notice ${await one.seen("feed-changed").count()}/${await one.seen("new-posts").count()}`); }
    await one.scrollToTheEnd(30); console.log(`      and at its end: ${(await one.reads()).slice(-60)}`); await one.shot("f1-first-tab");
    const sent = await scene.sends("dan", small, "a new one of Dan's"); await scene.posted("dan", sent.draft, 30); await sleep(6000); console.log(`      Dan posts: notice in the first tab ${await one.seen("new-posts").count()}, in the second ${await two.seen("new-posts").count()}`);
    await one.go("/people"); await sleep(1500); await one.go("/"); await sleep(4000); console.log(`      after a look at People: ${await authors(one)}`);
    await one.page.close(); await two.page.context().close();
  });
  await step("2", "follow and unfollow quickly, ten times in two tabs, then look", async () => {
    const one = await tab(c, "ana", "/people/dan"), two = await tab(c, "ana", "/people/dan");
    for (let i = 0; i < 10; i++) await Promise.all([one, two].map((t) => t.page.locator('[data-testid="follow"],[data-testid="unfollow"]').first().click({ timeout: 3000 }).catch(() => {})));
    await sleep(6000); const follows = (await ana.json("GET", "/api/people/dan")).followedByMe; const rows = (await storedFeed("ana")).filter((e) => e.author === "dan").length; const api = (await wholeFeed(ana)).filter((p) => p.authorId === "dan").length;
    const all = (await dan.json("GET", "/api/people/dan/posts?limit=50")).total; check(follows ? rows === all && api === all : rows === 0 && api === 0, "the stored feed fits how things stand", `follows ${follows}, ${rows} rows, ${api} in the API, Dan has ${all}`);
    for (const [n, t] of [["one", one], ["two", two]] as const) { const says = await t.by("unfollow").count() ? "follows" : "doesn't"; console.log(`      tab ${n}'s button says: ${says}`); }
    await one.page.close(); await two.page.close();
  });
  await step("3", "to the end of a long feed while three people post", async () => {
    await ana.json("PUT", "/api/people/dan/follow"); await sleep(3000); const w = await tab(c, "ana", "/"); await within(10, "posts", async () => (await w.posts()).length >= 20);
    const going = (async () => { for (let i = 0; i < 4; i++) await Promise.all([scene.sends("dan", small, `while she scrolls ${i}`), scene.sends("ben", small, `while she scrolls ${i}`), scene.sends("cleo", small, `while she scrolls ${i}`)]); })();
    const shown = await scroll(w); await going; check(shown.length === new Set(shown).size, "nothing twice", shown.length); await within(20, "a notice", async () => (await w.seen("new-posts").count()) > 0); await sleep(9000); console.log(`      the notice: ${await w.seen("new-posts").innerText()}`); await w.shot("f3-notice");
    await w.seen("new-posts").click(); await sleep(2500); check((await w.page.evaluate(() => scrollY)) < 30, "it goes to the top"); await right(w, "after pressing it"); await w.page.close();
  });
  await step("4", "a video and five photos that finish together", async () => {
    const w = await tab(c, "ana", "/"); await within(10, "posts", async () => (await w.posts()).length >= 20);
    const v = await scene.sends("cleo", film, "a film"); const p = await Promise.all([1, 2, 3, 4, 5].map((i) => scene.sends(i % 2 ? "ben" : "dan", small, `together ${i}`)));
    for (const [x, who] of [[v, "cleo"], ...p.map((d, i) => [d, (i + 1) % 2 ? "ben" : "dan"])] as any) await scene.posted(who, x.draft, 90);
    await sleep(5000); await w.pressNews(); await sleep(1500); await right(w, "then"); await w.page.close();
  });
  await step("5", "a popular account followed and unfollowed, with the feed open in the other tab", async () => {
    const feed = await tab(c, "ana", "/"), other = await tab(c, "ana", "/people/the-gallery"); await within(10, "posts", async () => (await feed.posts()).length >= 20);
    for (let round = 1; round <= 3; round++) {
      await press(other, "follow"); await other.by("unfollow").waitFor(); const at = Date.now();
      await within(15, "its posts are in the open feed", async () => (await wholeFeed(ana)).some((p) => p.authorId === "the-gallery")); await sleep(5000); await feed.pressNews(); await sleep(1500); await scroll(feed); check((await authors(feed)).includes("the-gallery"), `round ${round}: followed, they are on the open page`, `${Date.now() - at} ms`);
      await press(other, "unfollow"); await other.by("follow").waitFor(); await sleep(8000); await feed.pressNews(); await sleep(1500); check(!(await authors(feed)).includes("the-gallery"), `round ${round}: unfollowed, they are gone from it`, `${await authors(feed)}; notice ${await feed.seen("feed-changed").count()}`); await feed.page.evaluate(() => scrollTo(0, 0));
    }
    await feed.page.close(); await other.page.close();
  });
  await step("6", "a profile of 100 posts, scrolled, a post opened, and back", async () => {
    const w = await tab(c, "ana", "/people/cleo"); await within(10, "a grid", async () => (await w.by("grid").locator("li").count()) > 20); for (let i = 0; i < 12; i++) { await w.scrollOn(); await sleep(150); }
    const n = await w.by("grid").locator("li").count(), total = (await ana.json("GET", "/api/people/cleo/posts?limit=1")).total; check(n === total, "every post is in the grid", `${n} of ${total}`);
    const y = await w.page.evaluate(() => scrollY); await w.by("grid").locator("li a").nth(n - 2).click(); await sleep(800); await w.page.goBack(); await sleep(800); check(Math.abs((await w.page.evaluate(() => scrollY)) - y) < 60, "back where she was", `${y} and ${await w.page.evaluate(() => scrollY)}`);
    await w.go("/"); await within(10, "posts", async () => (await w.posts()).length >= 20); for (let i = 0; i < 8; i++) { await w.scrollOn(); await sleep(150); } const at = await w.page.evaluate(() => scrollY); const top = (await w.posts()).find((p) => p.top > 0)!; await w.page.locator(`[data-testid="post-${top.id}"] a[href^="/posts/"]`).first().click(); await sleep(800); await w.page.goBack(); await sleep(800);
    const now = await w.page.evaluate(() => scrollY); check(Math.abs(now - at) < 400, "the feed too", `${at} and ${now}`); await w.page.close();
  });
  await c.close();
}));
