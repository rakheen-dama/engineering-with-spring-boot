import { photo } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import type { Somebody } from "../support/people";
import { wholeFeed } from "../support/posting";
import { newestFirst, postsBy, storedFeed } from "../support/rows";
import { by, named, within } from "../support/wait";

// ACCEPTANCE.md J4. Following, scrolling and unfollowing.

const newest = (ids: string[]) => ids.toSorted().at(-1)!;
const ofDan = (somebody: Somebody, from: number) => somebody.history.of("dan", from);

/** Presses a button on Dan's profile, and goes back to the feed within the page. `pressed` is the moment of the press, `answered` that of the answer. */
async function onDansProfile(ana: Somebody, button: "follow" | "unfollow") {
  await ana.app.go("/people");
  await ana.app.go("/people/dan");
  await expect(ana.app.seen(button)).toBeEnabled();
  const answer = ana.page.waitForResponse((r) => new URL(r.url()).pathname === "/api/people/dan/follow" && ["PUT", "DELETE"].includes(r.request().method()));
  const pressed = Date.now();
  await ana.app.seen(button).click();
  expect((await answer).status(), button).toBe(200);
  const answered = Date.now();
  await ana.app.go("/");
  return { pressed, answered };
}

/** Scrolls until all of these are on the page, by then. They stand in the order of their times. `sign`: once this one is at the top, the rest has come, too. */
async function allAreThere(ana: Somebody, ids: string[], sign: string, deadline: number, what: string) {
  const wanted = ids.toSorted().reverse();
  let there: string[] = [];
  await by(deadline, what, async () => {
    await ana.app.pressNews();
    const posts = (await ana.app.posts()).map((p) => p.id);
    there = posts.filter((id) => wanted.includes(id));
    if (there.length >= wanted.length) return true;
    if (there.includes(sign)) await ana.app.scrollOn();
  }, 50).catch((e) => {
    throw new Error(`${e.message}; ${there.length} of ${wanted.length} are there`);
  });
  expect(there, `${what}: each once, newest first, where their times put them`).toEqual(wanted);
}

/**
 * A page that the stored feed doesn't fill is built on the spot from whom she follows now (contracts/feeds.md, "A page"), so it is right whatever is stored:
 * what the worker did shows in the rows.
 */
const rowsOfDan = async () => (await storedFeed("ana")).filter((e) => e.author === "dan").map((e) => e.post);

test("J4 following, scrolling and unfollowing", async ({ journey }) => {
  test.setTimeout(10 * 60_000);
  const [his, bens] = [await photo("j4-dan", { seed: 41, width: 900, height: 700 }), await photo("j4-ben", { seed: 42, width: 900, height: 700 })];
  await journey.begins({ ana: ["ben"] });
  const dans: string[] = [], others: string[] = [];
  await test.step("Dan has 30 posts of this journey, and some of Ben's are older, some newer, some in between", async () => {
    // So that her second page, too, is one that what is stored fills (step 3): two pages of 20 and one more, with the 34 below.
    const older = 41 - 34 - (await postsBy("ben")).length - (await postsBy("dan")).length;
    if (older > 0) await journey.has("ben", bens, Array.from({ length: older }, (_, i) => `Ben, older ${i + 1}`));
    for (const round of [0, 1, 2]) {
      others.push(...(await journey.has("ben", bens, [`Ben ${round + 1}`])));
      dans.push(...(await journey.has("dan", his, Array.from({ length: 10 }, (_, i) => `Dan ${round * 10 + i + 1}`))));
    }
    others.push(...(await journey.has("ben", bens, ["Ben 4"])));
  });
  const [ana, ben, dan] = [await journey.person("ana"), await journey.person("ben", "/new"), await journey.person("dan", "/new")];
  await ana.app.shows(Date.now() + 15_000, "setup: Ana's feed shows Ben's posts", (posts) => others.every((id) => posts.some((p) => p.id === id)));
  expect((await wholeFeed(ana.person)).filter((p) => p.authorId === "dan"), "setup: and none of Dan's").toEqual([]);

  await test.step("1. Ana follows Dan on his profile, and goes back to her feed", async () => {
    const { pressed } = await onDansProfile(ana, "follow");
    await allAreThere(ana, [...dans, ...others], newest(dans), pressed + 10_000, "within 10 s all 30 are in her feed, between Ben's");
    took("J4.1 all 30 are in Ana's feed", pressed, 10);
    await by(pressed + 10_000, "within 10 s all 30 are stored in Ana's feed", async () => {
      const rows = await rowsOfDan();
      return dans.every((id) => rows.includes(id));
    });
  });

  await test.step("2. she scrolls to the end while Ben posts", async () => {
    await ana.app.open("/"); // from the top
    const from = Date.now();
    await ana.app.shows(from + 15_000, "her feed is open", (posts) => posts.length > 0);
    await ana.app.scrollOn();
    const sent = await ben.posts(bens, journey.caption("Ben, while she scrolls"));
    const fresh = await journey.posted("ben", sent.draft, sent.at + 60_000);
    await within(20, "setup: it is in her feed by now", async () => (await ana.person.json("GET", "/api/feed?limit=1")).items[0]?.id === fresh.id);
    const all = (await wholeFeed(ana.person)).map((p) => p.id);
    expect((await ana.app.posts()).length, "setup: and she hasn't seen the end yet").toBeLessThan(all.length - 1);
    await expect(ana.app.seen("feed-end")).toHaveCount(0);
    await ana.app.scrollToTheEnd(60);

    expect(ana.history.disorder(from), "no post is repeated, at no moment").toEqual([]);
    const but = (ids: string[]) => ids.filter((id) => id !== fresh.id);
    expect(but((await ana.app.posts()).map((p) => p.id)), "what she has at the end, with the new one left out, is what the API says").toEqual(but(all));
    expect(but(ana.history.everything(from)), "and so is all she has seen").toEqual(but(all));
    const rows = [...(await postsBy("ben")), ...(await postsBy("dan"))].sort(newestFirst).map((p) => p.id);
    expect(all, "which is every post of Ben's and Dan's").toEqual(rows);
  });

  await test.step("3. Ana unfollows Dan: his posts leave her page at once, and the feed within 10 s", async () => {
    // With her first page only, so that scrolling on fetches others while the stored feed still has his posts: those the page has to hide by itself.
    await ana.app.open("/");
    await ana.app.shows(Date.now() + 15_000, "setup: his posts are on her page", (posts) => posts.filter((p) => p.author === "dan").length > 5);
    const later: Promise<number>[] = []; // how many of Dan's came in each page after the first
    ana.page.on("response", (r) => {
      const { pathname, searchParams } = new URL(r.url());
      if (pathname === "/api/feed" && searchParams.has("cursor")) later.push(r.json().then((page) => page.items.filter((p: { authorId: string }) => p.authorId === "dan").length, () => 0));
    });
    const before = later.length;
    const { pressed, answered } = await onDansProfile(ana, "unfollow");
    await ana.app.shows(answered + 15_000, "her feed is open again, with Ben's posts", (posts) => posts.some((p) => p.author === "ben"));
    const gone = by(pressed + 10_000, "within 10 s the feed through the API has none of Dan's", async () => !(await wholeFeed(ana.person, 20)).some((p) => p.authorId === "dan"), 200).then(() => took("J4.3 the API has none of Dan's", pressed, 10))
      .then(() => by(pressed + 10_000, "within 10 s no row of Dan's is stored in Ana's feed", async () => (await rowsOfDan()).length === 0, 200));
    gone.catch(() => {});
    await ana.app.scrollToTheEnd(60); // also when she scrolls on
    await named(answered + 1000);
    expect(ofDan(ana, answered + 1000).map((l) => `${((l.at - answered) / 1000).toFixed(1)} s after the answer`), "none of Dan's posts is on her page, from 1 s after the answer on").toEqual([]);
    expect(ana.history.since(answered).some((l) => l.posts!.length > 0), "setup: and her page did show posts").toBe(true);
    expect(Math.max(0, ...(await Promise.all(later.slice(before)))), "setup: a page she scrolled to still had posts of Dan's, and hers didn't show them").toBeGreaterThan(0);
    await gone;

    // Dan posts again, and Ben right after him: that Ben's post comes shows that Dan's could have.
    const again = await dan.posts(his, journey.caption("Dan, unfollowed"));
    const control = await ben.posts(bens, journey.caption("Ben, still followed"));
    const [late, bensPost] = await Promise.all([journey.posted("dan", again.draft, again.at + 60_000), journey.posted("ben", control.draft, control.at + 60_000)]);
    const without = async () => {
      expect((await wholeFeed(ana.person, 20)).filter((p) => p.authorId === "dan").map((p) => p.caption), "Dan's posts stay out of the feed through the API").toEqual([]);
      expect(await rowsOfDan(), "and no row of his comes into Ana's stored feed").toEqual([]);
    };
    await ana.app.shows(late.seen + 15_000, "setup: Ben's newest post comes within those 15 s", (posts) => posts.some((p) => p.id === bensPost.id));
    while (Date.now() < late.seen + 15_000) {
      await without();
      await ana.app.pressNews();
      await named(Math.min(Date.now() + 500, late.seen + 15_000));
    }
    await without();
    expect((await ana.app.posts()).filter((p) => p.author === "dan"), "15 s after that post exists it isn't on her page").toEqual([]);
    dans.push(late.id);

    await without(); // "never appears later" ends where she follows him again: then it has to
    const neverSince = ofDan(ana, answered + 1000);
    expect(neverSince.map((l) => `${((l.at - late.seen) / 1000).toFixed(1)} s after his new post`), "and none of his was on her page at any moment until she follows him again").toEqual([]);

    const followed = await onDansProfile(ana, "follow");
    await allAreThere(ana, dans, newest(dans), followed.pressed + 10_000, "within 10 s his posts are back, all 31");
    took("J4.3 all 31 are back", followed.pressed, 10);
    const through = (await wholeFeed(ana.person)).map((p) => p.id);
    expect(dans.filter((id) => !through.includes(id)), "and through the API").toEqual([]);
    const rows = await rowsOfDan();
    expect(dans.filter((id) => !rows.includes(id)), "and stored").toEqual([]);
  });
});
