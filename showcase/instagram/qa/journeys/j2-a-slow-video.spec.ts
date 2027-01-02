import { photo, video } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import { becomes, draftNow, wholeFeed, type Draft } from "../support/posting";
import { raw } from "../support/raw";
import { EDGE_URL } from "../support/env";
import { PEOPLE, type Who } from "../support/screen";
import { named, within } from "../support/wait";
import { plays } from "../support/watching";

// ACCEPTANCE.md J2. A slow video doesn't get lost.

test("J2 a slow video doesn't get lost", async ({ journey }) => {
  const [film, first, second, small] = [await video("j2-sixty", 60, 21), await photo("j2-first", { seed: 22 }), await photo("j2-second", { seed: 23 }), await photo("j2-before", { seed: 24 })];
  await journey.begins({ ana: ["ben", "cleo"] });
  // So that the feed goes on below Cleo's photos: otherwise nobody can scroll past them.
  await journey.has("ben", small, ["before 1", "before 2", "before 3", "before 4"]);
  const [ana, ben, cleo] = [await journey.person("ana"), await journey.person("ben"), await journey.person("cleo")];
  const caption = journey.caption("The ferry, all of it");
  const everybody = Object.keys(PEOPLE) as Who[];

  /** In whose feed the video is, by its caption or its files. */
  const whoHasIt = async (draft: string): Promise<string[]> => {
    const feeds = await Promise.all(everybody.map(async (who) => [who, await wholeFeed(journey.people[who])] as const));
    return feeds.filter(([, posts]) => posts.some((p) => p.caption === caption || p.video?.playlistUrl.includes(draft))).map(([who]) => who);
  };

  let draft = "";
  const photos: string[] = [];
  const looks = { feeds: 0, addresses: 0 };
  const problems: string[] = [];
  let watching = Promise.resolve();

  await test.step("1. Ben posts a video of 60 s, and while it is processing Cleo posts two photos and Ana scrolls past them", async () => {
    const sent = await ben.posts(film, caption);
    draft = sent.draft;
    await becomes(ben.person, draft, "processing", sent.at + 60_000);

    // From now on, again and again. What was seen counts only if the draft is asked afterwards and still isn't there yet: then it wasn't before, either.
    watching = (async () => {
      for (;; await named(Date.now() + 500)) {
        const has = await whoHasIt(draft);
        const shown = (await ana.app.posts()).some((p) => p.caption === caption);
        const [post, playlist] = [await ana.person.call("GET", `/api/posts/${draft}`), await raw(`${EDGE_URL}/media/${draft}/master.m3u8`)];
        const steps = (await ben.person.call("GET", `/api/drafts/${draft}/steps`)).body;
        const now = await draftNow(ben.person, draft);
        if (post.status !== 404 || post.body.code !== "not-found") problems.push(`the draft's id as a post's address answers ${post.status} ${post.body?.code ?? ""}`);
        if (now.status !== "processing") break;
        looks.feeds++;
        if (has.length || shown) problems.push(`while it is processing the video is in the feed of ${has.join(", ") || "Ana, on the page"}`);
        // The playlist is the last file to be stored, a moment before the post is there: as long as pieces are still to be made, it can't be.
        if (!steps?.pieces || steps.pieces.done < steps.pieces.total) {
          looks.addresses++;
          if (playlist.status !== 404) problems.push(`while pieces are being made the playlist answers ${playlist.status}`);
        }
      }
    })();
    watching.catch(() => {});

    for (const [file, what] of [[first, "First of two"], [second, "Second of two"]] as const) await (await cleo.posts(file, journey.caption(what))).finished;
    const both = await ana.app.shows(Date.now() + 40_000, "Cleo's two photos are in Ana's feed", (posts) => {
      const hers = posts.filter((p) => p.author === "cleo" && p.caption.startsWith(journey.caption("")));
      return hers.length === 2 && hers;
    });
    photos.push(...both.map((p) => p.id));
    await within(15, "Ana has scrolled past them", async () => {
      const hers = (await ana.app.posts()).filter((p) => photos.includes(p.id));
      if (hers.length === 2 && hers.every((p) => p.bottom < 0)) return true;
      await ana.app.scrollOn();
    }, 100);
    expect((await draftNow(ben.person, draft)).status, "setup: and all that while the video is still processing").toBe("processing");
  });

  let posted: Draft & { seen: number };
  await test.step("2. processing finishes: Ben's draft says posted", async () => {
    await ben.app.open("/drafts");
    posted = await becomes(ben.person, draft, "posted", Date.now() + 180_000);
    const deadline = posted.seen + 15_000;
    const id = posted.postId!;
    await ana.app.shows(deadline, "within 15 s the video is in Ana's feed", (posts) => posts.some((p) => p.id === id));
    await watching; // it has ended by itself
    expect([...new Set(problems)], "step 1, still: until it was posted the video was in nobody's feed, and its draft's id led nowhere").toEqual([]);
    expect((await ana.app.posts()).filter((p) => p.id === id), "exactly once").toHaveLength(1);
    await plays(ana.app.post(id).locator("video"), deadline, "within 15 s the video plays in Ana's feed");
    took("J2.2 the video is in Ana's feed, and plays", posted.seen, 15, ana);

    const order = (await ana.app.posts()).map((p) => p.id);
    for (const photo of photos) expect(order.indexOf(id), "above Cleo's two photos").toBeLessThan(order.indexOf(photo));
    for (const photo of photos) expect(order, "setup: which are both there").toContain(photo);
    expect(ana.history.disorder(posted.seen), "and at no moment twice").toEqual([]);
    await expect(ben.app.draft(draft), "Ben's page says so, too").toHaveAttribute("data-status", "posted", { timeout: 10_000 });
    const inFeed = (await wholeFeed(ana.person)).filter((p) => p.caption === caption || p.video?.playlistUrl.includes(draft));
    expect(inFeed.map((p) => p.id), "through the API: exactly once").toEqual([id]);
  });

  await test.step("1. and the looks that found nothing until then could have found it", async () => {
    console.log(`  J2.1: looked ${looks.feeds} times into five feeds, and ${looks.addresses} times for the playlist`);
    expect(looks.feeds, "setup: somebody looked").toBeGreaterThan(2);
    expect(looks.addresses, "setup: somebody asked for the playlist").toBeGreaterThan(2);
    // The same looks find it now.
    expect(await whoHasIt(draft), "setup: the same look finds it once it is posted").toEqual(["ana"]);
    expect((await raw(`${EDGE_URL}/media/${draft}/master.m3u8`)).status, "setup: and the playlist").toBe(200);
    expect((await ana.person.call("GET", `/api/posts/${posted.postId}`)).status, "setup: and the post").toBe(200);
    expect((await ana.person.call("GET", `/api/posts/${draft}`)).status, "the draft's id still leads nowhere").toBe(404);
  });
});
