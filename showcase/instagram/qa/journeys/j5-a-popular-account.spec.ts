import { photo } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import { copiesOf } from "../support/rows";
import { within } from "../support/wait";

// ACCEPTANCE.md J5. A popular account. The three follow Dan as well: "the others" among which the post has its place are his.

test("J5 a popular account", async ({ journey }) => {
  const [hers, his] = [await photo("j5-gallery", { seed: 51 }), await photo("j5-dan", { seed: 52 })];
  await journey.begins({ ana: ["the-gallery", "dan"], ben: ["the-gallery", "dan"], cleo: ["the-gallery", "dan"] });
  const [older] = await journey.has("dan", his, ["older than The Gallery's"]);
  const readers = [await journey.person("ana"), await journey.person("ben"), await journey.person("cleo")];
  await Promise.all(readers.map((r) => r.app.shows(Date.now() + 15_000, `setup: ${r.name}'s feed is open`, (posts) => posts[0]?.id === older)));

  await test.step("1. The Gallery posts a photo", async () => {
    const caption = journey.caption("New on our walls");
    const sent = await journey.posts("the-gallery", hers, "New on our walls");
    await Promise.all(readers.map(async (r) => {
      await r.app.shows(sent.at + 20_000, `${r.name} has it within 20 s`, (posts) => posts.some((p) => p.caption === caption));
      took(`J5.1 ${r.name} has it`, sent.at, 20, r);
    }));
    const { id } = await journey.posted("the-gallery", sent.draft, Date.now() + 10_000);
    const places = (r: (typeof readers)[number], ids: string[]) => r.app.posts().then((posts) => posts.map((p) => p.id).filter((p) => ids.includes(p)));
    for (const r of readers) expect(await places(r, [id, older]), `${r.name} has it above Dan's older one`).toEqual([id, older]);

    const [newer] = await journey.has("dan", his, ["newer than The Gallery's"]);
    for (const r of readers) {
      await r.app.shows(Date.now() + 15_000, `setup: ${r.name} has Dan's newer post`, (posts) => posts.some((p) => p.id === newer));
      expect(await places(r, [id, older, newer]), `${r.name} has it below Dan's newer one: in the place its time gives it`).toEqual([newer, id, older]);
      expect(r.history.disorder(sent.at), `${r.name}'s feed was in order at every moment`).toEqual([]);
    }

    // Nobody has a copy, and the worker has been there: it has dealt with this post, and with a later one.
    const copies = await within(20, "setup: the worker has dealt with the post", async () => {
      const now = await readers[0].person.json("GET", `/api/posts/${id}/copies`);
      return now.parts > 0 && now;
    });
    await expect.poll(async () => (await copiesOf(newer)).map((c) => c.reader), { message: "setup: the same look finds the copies of Dan's post", timeout: 20_000 }).toEqual(["ana", "ben", "cleo"]);
    expect(await copiesOf(id), "no row in feed-entries has The Gallery's post").toEqual([]);
    expect(copies).toMatchObject({ popular: true, copies: 0 });
  });
});
