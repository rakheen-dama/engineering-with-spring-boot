import { EDGE_URL } from "../support/env";
import { hugePhoto, MIB, photo, probe, textAsPhoto, threeMinutes } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import { becomes, draftNow } from "../support/posting";
import { raw } from "../support/raw";
import { postsOfDraft, postsWithCaption } from "../support/rows";
import { TEXT } from "../support/screen";
import { published } from "../support/storage";
import { left } from "../support/wait";

// ACCEPTANCE.md J8. Files that aren't what they claim.

test("J8 files that aren't what they claim", async ({ journey }) => {
  const [text, huge, long, good] = [await textAsPhoto(), await hugePhoto(), await threeMinutes(), await photo("j8-good", { seed: 82 })];
  expect(huge.bytes, "setup: well under 8 MB").toBeLessThan(4 * MIB);
  expect(long.bytes, "setup: well under 200 MB").toBeLessThan(100 * MIB);
  expect((await probe(long.path)).seconds, "setup: 3 minutes").toBe(180);
  await journey.begins({});
  const ben = await journey.person("ben", "/new");

  await test.step("1. a text, a huge photo and a long video, and right after them a good photo", async () => {
    const bad = [
      { what: "a text named .jpg", file: text, reason: "not-a-photo", says: TEXT.notAPhoto },
      { what: "a photo of 20,000 × 20,000 pixels", file: huge, reason: "picture-too-large", says: TEXT.tooLarge },
      { what: "a video of 3 minutes", file: long, reason: "too-long", says: TEXT.tooLong },
    ];
    // Each has 60 s of its own, from its own press, and is watched from then on.
    const sent = [];
    for (const one of bad) {
      const { draft, at, finished } = await ben.posts(one.file, journey.caption(one.what));
      const refused = becomes(ben.person, draft, "refused", at + 60_000, `within 60 s ${one.what} is refused`);
      refused.catch(() => {});
      sent.push({ ...one, draft, at, refused });
      await finished;
    }
    const fine = await ben.posts(good, journey.caption("a good one"));
    const posted = journey.posted("ben", fine.draft, fine.at + 30_000, "a good photo, sent right after them, is posted within 30 s").then((p) => (took("J8.1 the good photo is posted", fine.at, 30), p));
    posted.catch(() => {});
    await fine.finished;
    await ben.app.open("/drafts");

    await Promise.all(sent.map(async ({ what, draft, at, refused, reason, says }) => {
      const now = await refused;
      took(`J8.1 ${what} is refused`, at, 60);
      expect(now.refusal!.reason, what).toBe(reason);
      expect(now.refusal!.text, `${what}: in plain words`).toMatch(says);
      const row = ben.app.draft(draft);
      const why = `within 60 s the page says that ${what} is refused, and why`;
      await expect(row, why).toHaveAttribute("data-status", "refused", { timeout: left(at + 60_000, why) });
      await expect(row.getByTestId("refusal").filter({ visible: true }), why).toContainText(says, { timeout: left(at + 60_000, why) });
    }));
    const { id } = await posted;

    // None of them, and nothing of them; and the same looks find the good one.
    for (const { what, draft } of sent) {
      expect((await draftNow(ben.person, draft)).postId, `${what} has no post`).toBeNull();
      expect([...(await postsOfDraft(draft)), ...(await postsWithCaption(journey.caption(what)))], `${what} is no post`).toEqual([]);
      expect(await published(draft), `nothing of it is published: ${what}`).toEqual([]);
      for (const name of ["320.webp", "1080.jpg", "master.m3u8"]) expect((await raw(`${EDGE_URL}/media/${draft}/${name}`)).status, `${what}: ${name} at the edge`).toBe(404);
    }
    expect((await postsOfDraft(fine.draft)).map((p) => p.id), "setup: the same look finds the good one's post").toEqual([id]);
    expect((await published(fine.draft)).length, "setup: and its files").toBeGreaterThanOrEqual(6);
    expect((await raw(`${EDGE_URL}/media/${fine.draft}/320.webp`)).status, "setup: and the edge has them").toBe(200);
    const his = (await ben.person.json("GET", "/api/people/ben/posts?limit=50")).items.map((p: { caption: string }) => p.caption).filter((c: string) => c.startsWith(journey.caption("")));
    expect(his, "his profile has the good one alone").toEqual([journey.caption("a good one")]);
  });
});
