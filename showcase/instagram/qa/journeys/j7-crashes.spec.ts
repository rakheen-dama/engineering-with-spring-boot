import { photo, video } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import { copiesOf, postsOfDraft, postsWithCaption } from "../support/rows";
import { piecesMade } from "../support/storage";
import { by, named } from "../support/wait";
import { plays, playsToItsEnd } from "../support/watching";

// ACCEPTANCE.md J7. Crashes. Triggered from outside, with SIGKILL.

test("J7 crashes", async ({ journey }) => {
  test.setTimeout(12 * 60_000);
  const [film, picture] = [await video("j7-sixty", 60, 71), await photo("j7-photo", { seed: 72 })];
  await journey.begins({ ana: ["ben"], cleo: ["ben"] });
  const ben = await journey.person("ben", "/new");

  await test.step("1. processing-service is killed while a video is being made, and started again", async () => {
    const caption = journey.caption("A film with a crash in it");
    const { draft, at } = await ben.posts(film, caption);
    const before = await by(at + 120_000, "setup: at least 5 pieces are done", async () => {
      const { pieces } = (await ben.person.call("GET", `/api/drafts/${draft}/steps`)).body;
      return pieces?.done >= 5 && pieces;
    }, 100);
    await journey.kill("processing-service");
    const started = await journey.start("processing-service");
    // Nobody could be asked between the look and the kill, so storage is asked how far it was: processing needs seconds to come up.
    const there = await piecesMade(draft);
    console.log(`  J7.1: ${before.done} of ${before.total} pieces were done at the last look, ${there} are in storage after the kill`);
    expect(before.total, "setup: 45 pieces").toBe(45);
    // None in storage: then pieces aren't put there one by one, and the look right before the kill has to do.
    for (const pieces of there ? [before.done, there] : [before.done]) expect(pieces >= 5 && pieces <= 30, `setup: killed in the middle: ${pieces} pieces are between 5 and 30`).toBe(true);

    const post = await journey.posted("ben", draft, started + 180_000, "within 3 minutes of the start there is a post");
    took("J7.1 the video is posted", started, 180);
    const one = async (when: string) => {
      expect((await postsOfDraft(draft)).map((p) => p.id), `one post, ${when}`).toEqual([post.id]);
      expect((await postsWithCaption(caption)).map((p) => p.id), `one post with this caption, ${when}`).toEqual([post.id]);
    };
    await one("as soon as it is there");
    const ana = await journey.person("ana");
    await ana.app.shows(Date.now() + 15_000, "it is in Ana's feed", (posts) => posts[0]?.id === post.id);
    const film60 = ana.app.post(post.id).locator("video");
    await plays(film60, Date.now() + 15_000, "it plays");
    await playsToItsEnd(film60, 60, "the video"); // a minute, in which a second post would show
    await one("a minute later");
    expect(ana.history.disorder(0), "and once on the page").toEqual([]);
    await ana.close();
  });

  await test.step("2. feed-worker is killed, Ben posts a photo, and feed-worker is started when it is posted", async () => {
    const readers = [await journey.person("ana"), await journey.person("cleo")];
    await journey.kill("feed-worker");
    const sent = await ben.posts(picture, journey.caption("A photo for nobody, yet"));
    const { id } = await journey.posted("ben", sent.draft, sent.at + 60_000);
    expect(await copiesOf(id), "setup: without feed-worker nobody has it").toEqual([]);
    const started = await journey.start("feed-worker");
    await Promise.all(readers.map(async (r) => {
      await r.app.shows(started + 60_000, `within 60 s of the start ${r.name} has it`, (posts) => posts.some((p) => p.id === id));
      took(`J7.2 ${r.name} has it`, started, 60, r);
    }));
    // A message that is handled a second time comes back once it isn't hidden any more, after 30 s (contracts/events.md).
    const until = Date.now() + 32_000;
    do {
      expect((await copiesOf(id)).map((c) => c.reader), "one row in feed-entries for each of the two").toEqual(["ana", "cleo"]);
      for (const r of readers) expect((await r.app.posts()).filter((p) => p.id === id), `one post on ${r.name}'s page`).toHaveLength(1);
      await named(Math.min(until, Date.now() + 1000));
    } while (Date.now() < until);
    for (const r of readers) expect(r.history.disorder(started), `and never two on ${r.name}'s`).toEqual([]);
  });
});
