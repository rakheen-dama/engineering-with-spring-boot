import { photo } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import { wholeFeed, type Feed } from "../support/posting";
import { storedFeed } from "../support/rows";
import { TEXT } from "../support/screen";
import { left, named } from "../support/wait";

// ACCEPTANCE.md J6. follow-service is stopped. Triggered from outside.

test("J6 follow-service is stopped", async ({ journey }) => {
  const [before, meanwhile] = [await photo("j6-before", { seed: 61, width: 900, height: 700 }), await photo("j6-meanwhile", { seed: 62 })];
  await journey.begins({ ana: ["ben"] });
  const missing = 20 - (await storedFeed("ana")).length;
  if (missing > 0) await journey.has("ben", before, Array.from({ length: missing }, (_, i) => `before ${i + 1}`));
  const ben = await journey.person("ben", "/new");
  const ana = await journey.person("ana", "/people");
  await expect.poll(async () => (await storedFeed("ana")).length, "setup: her stored feed has at least 20 posts").toBeGreaterThanOrEqual(20);
  const stored = (await storedFeed("ana")).map((e) => e.post);
  const whole: Feed = await ana.person.json("GET", "/api/feed");
  const everyPost = (await wholeFeed(ana.person)).map((p) => p.id);
  expect([whole.partial, whole.items.map((p) => p.id)], "setup: with follow-service it isn't partial").toEqual([false, stored.slice(0, 20)]);

  let fresh = "";
  const caption = journey.caption("Taken while nobody knew who follows whom");
  await test.step("1. follow-service is stopped, and Ana opens her feed", async () => {
    const stopped = await journey.stop("follow-service");
    // Which popular accounts she follows is kept for 5 s (contracts/feeds.md), and so long her feed may rightly still be whole. So the API is asked until it says
    // `partial`, and then twice more. Every answer on the way has the stored posts, and comes within 1 s.
    let [partial, whole, slowest] = [0, 0, 0];
    while (partial < 3) {
      const at = performance.now();
      const answer = await ana.person.call("GET", "/api/feed");
      const ms = Math.round(performance.now() - at);
      const which = `answer ${partial + whole + 1}, ${((Date.now() - stopped) / 1000).toFixed(1)} s after the stop`;
      slowest = Math.max(slowest, ms);
      expect(answer.status, which).toBe(200);
      expect(ms, `${which}: the API answers within 1 s`).toBeLessThanOrEqual(1000);
      expect(answer.body.items.map((p: { id: string }) => p.id), `${which}: with the stored posts`).toEqual(stored.slice(0, 20));
      if (answer.body.partial) partial++;
      else {
        whole++;
        expect(partial, `${which}: once partial, it stays so`).toBe(0);
        left(stopped + 10_000, "the API says partial");
      }
      await named(Date.now() + 250);
    }
    console.log(`  J6.1: ${whole} whole answers, then ${partial} partial ones; the slowest took ${slowest} ms of 1000`);
    await ana.app.open("/");
    await ana.app.shows(Date.now() + 15_000, "the page shows the stored posts", (posts) => stored.slice(0, 20).every((id, i) => posts[i]?.id === id));
    await expect(ana.app.seen("feed-partial"), "and says that some posts are missing").toContainText(TEXT.someMissing);

    const sent = await ben.posts(meanwhile, caption);
    fresh = (await journey.posted("ben", sent.draft, sent.at + 60_000, "posting still works: Ben's photo gets posted")).id;
  });

  await test.step("2. it is started again", async () => {
    await expect(ana.app.seen("feed-partial"), "setup: until now the notice is there").toBeVisible();
    const started = await journey.start("follow-service");
    // Whole: the new post, and below it everything that was there before. First as much of it as the page has without scrolling, then to the end.
    const everything = [fresh, ...everyPost];
    await ana.app.shows(started + 30_000, "within 30 s the feed is whole: the notice is gone, Ben's photo is on top, and below it is what was there before", async (posts) =>
      posts.length >= 20 && posts.every((p, i) => p.id === everything[i]) && (await ana.app.seen("feed-partial").count()) === 0);
    took("J6.2 the feed is whole", started, 30);
    expect((await wholeFeed(ana.person)).map((p) => p.id), "through the API: the new post and everything from before, and nothing is partial").toEqual(everything);
    await ana.app.scrollToTheEnd(60);
    expect((await ana.app.posts()).map((p) => p.id), "on the page to its end: the same").toEqual(everything);
  });
});
