import { Cable } from "../support/cable";
import { doorLog } from "../support/door";
import { fortyMegabytes, partsOf } from "../support/files";
import { expect, test } from "../support/fixtures";
import { draftNow } from "../support/posting";
import { postsOfDraft, postsWithCaption } from "../support/rows";
import { named, within } from "../support/wait";

// ACCEPTANCE.md J3. An upload breaks off.

test("J3 an upload breaks off", async ({ journey }) => {
  const file = await fortyMegabytes("j3-forty", 31);
  expect(partsOf(file.bytes), "setup: 8 parts").toBe(8);
  await journey.begins({});
  const caption = journey.caption("Forty megabytes of harbour");
  let draft = "", postId = "";

  await test.step("1. four parts have arrived; the connection is cut and the browser closed", async () => {
    // The cable lets four parts through, and of any other the first half only: at the cut more of them are on their way.
    const cable = await Cable.laid(4);
    const ben = await journey.person("ben", "/new", { ownBrowser: true, cable });
    const door = await doorLog();
    draft = (await ben.posts(file, caption)).draft;
    const stored = async () => (await ben.person.json("GET", `/api/drafts/${draft}/upload`)).stored as number[];
    try {
      await within(60, "parts 1 to 4 have arrived", async () => (await stored()).join() === "1,2,3,4");
      await within(20, "setup: the first half of another part has gone through", () => cable.halfWay.size > 0);
    } finally {
      cable.cut();
    }
    await ben.context.setOffline(true);
    await ben.close();
    const broken = await within(20, "setup: the door has seen a part break off", async () => {
      const halves = (await door.parts(draft)).filter((p) => Number(p.part) > 4);
      return halves.length > 0 && halves;
    });
    expect(broken.filter((p) => p.status === 200), "setup: none of them arrived").toEqual([]);
    expect(await stored(), "storage has four").toEqual([1, 2, 3, 4]);
    expect((await draftNow(ben.person, draft)).status).toBe("uploading");
  });

  await test.step("1. the browser is opened again, and the same file chosen under My drafts", async () => {
    const door = await doorLog();
    const ben = await journey.person("ben", "/drafts", { ownBrowser: true });
    await expect(ben.app.draft(draft)).toHaveAttribute("data-status", "uploading");
    const finished = ben.app.finished();
    await ben.app.goOnWith(draft, file);
    await finished;
    const sent = (await door.parts(draft)).map((p) => `${p.part}: ${p.status}`).sort();
    expect(sent, "only parts 5 to 8 are sent, by the door's own log").toEqual(["5: 200", "6: 200", "7: 200", "8: 200"]);
    expect(ben.traffic.parts(draft).map((p) => p.part).sort(), "and by the browser's").toEqual([5, 6, 7, 8]);

    postId = (await journey.posted("ben", draft, Date.now() + 120_000)).id;
    expect((await postsOfDraft(draft)).map((p) => p.id), "one post results").toEqual([postId]);
    await expect(ben.app.draft(draft)).toHaveAttribute("data-post", postId);
  });

  await test.step("2. finish is sent twice more", async () => {
    const ben = journey.people.ben;
    for (const time of ["once more", "twice more"]) {
      const answer = await ben.call("POST", `/api/drafts/${draft}/finish`);
      expect([answer.status, answer.body?.postId], `${time}: 202, with the same post`).toEqual([202, postId]);
    }
    // A second run would begin with storage's event, which takes up to 5.5 s, and has 8 s of film to make: 20 s are enough for it to show.
    const until = Date.now() + 20_000;
    do {
      expect((await postsWithCaption(caption)).map((p) => [p.id, p.author]), "still one post of Ben's with this caption").toEqual([[postId, "ben"]]);
      await named(Math.min(until, Date.now() + 1000));
    } while (Date.now() < until);
    const his = (await ben.json("GET", "/api/people/ben/posts?limit=50")).items.filter((p: { caption: string }) => p.caption === caption);
    expect(his.map((p: { id: string }) => p.id), "and one on his profile").toEqual([postId]);
  });
});
