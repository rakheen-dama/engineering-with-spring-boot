import assert from "node:assert/strict";
import { test } from "node:test";
import type { FeedPage, Newest, Post } from "../../src/app/types.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { Circle } from "../../src/logic/circle.ts";
import { Feed } from "../../src/logic/feed.ts";

// The feed against a service whose answers the test gives, in whatever order it likes.

const post = (id: string, authorId = "ben") => ({ id, authorId, caption: id, kind: "photo" }) as Post;
const page = (ids: string[], more: Partial<FeedPage> = {}): FeedPage => ({
  items: ids.map((i) => (i.includes(":") ? post(i.split(":")[0], i.split(":")[1]) : post(i))), nextCursor: ids.at(-1)?.split(":")[0] ?? null, partial: false, missing: null, source: "stored", revision: 3, facts: [], ...more,
});
const newest = (ids: string[], revision = 3, partial = false): Newest => ({ items: ids.map((i) => ({ postId: i.split(":")[0], authorId: i.split(":")[1] ?? "ben" })), revision, partial });
const settle = async () => {
  for (let i = 0; i < 20; i++) await Promise.resolve();
};

function world() {
  const asked: { what: string; give: (a: unknown) => Promise<void>; fail: (e?: unknown) => Promise<void> }[] = [];
  const ask = (what: string) => new Promise<never>((resolve, reject) => asked.push({
    what,
    give: async (a) => (resolve(a as never), await settle()),
    fail: async (e = new ApiError(503, { code: "posts-unavailable" })) => (reject(e), await settle()),
  }));
  const w = { top: true, asked, circle: new Circle() };
  const feed = new Feed({ page: (cursor) => ask(`page ${cursor ?? "first"}`), newest: () => ask("newest"), hides: w.circle.hides, atTop: () => w.top, followedAgain: () => w.circle.followedAgain((id) => ask(`person ${id}`)) });
  w.circle.subscribe(feed.hidingChanged);
  const last = () => asked.at(-1)!;
  const open = async (p: FeedPage) => {
    void feed.look();
    await last().give(p);
  };
  const look = async (n: unknown) => {
    void feed.look();
    await last().give(n);
  };
  const ids = () => feed.visible().map((p) => p.id);
  return { ...w, w, feed, last, open, look, ids };
}

test("feed: pages in order, no post twice, and the end", async () => {
  const { feed, open, ids, last } = world();
  await open(page(["p9", "p8"]));
  void feed.more();
  assert.equal(last().what, "page p8");
  await last().give(page(["p8", "p7"]));
  void feed.more();
  await last().give(page(["p6"], { nextCursor: null }));
  assert.deepEqual(ids(), ["p9", "p8", "p7", "p6"]);
  assert.equal(feed.state.tail, "end");
});

test("feed: new posts wait behind a notice; pressing it asks for the first page again", async () => {
  const { feed, open, look, ids, last } = world();
  await open(page(["p5", "p4"]));
  await look(newest(["p7", "p6", "p5", "p4"]));
  assert.deepEqual([ids(), feed.state.notice], [["p5", "p4"], { kind: "new", count: 2, more: false }]);
  void feed.reload();
  await last().give(page(["p7", "p6", "p5", "p4"]));
  assert.deepEqual([ids(), feed.state.notice], [["p7", "p6", "p5", "p4"], null]);
});

test("feed: an answer to a question from before the last reload is thrown away", async () => {
  const { feed, open, ids, last, asked } = world();
  await open(page(["p5", "p4"]));
  void feed.look();
  void feed.more();
  const [oldNewest, oldMore] = asked.slice(-2);
  void feed.reload();
  const reload = last();
  await reload.give(page(["p7", "p6"], { revision: 5 }));
  await oldMore.give(page(["p3"]));
  await oldNewest.give(newest(["p9", "p8", "p7"], 9));
  assert.deepEqual([ids(), feed.state.notice, feed.state.revision, feed.state.tail], [["p7", "p6"], null, 5, "more"]);
  assert.equal(last(), reload, "and it makes nobody ask again");
});

test("feed: pressed again while the answer is on its way asks nothing more; after a failure it asks again", async () => {
  const { feed, open, ids, asked, last } = world();
  await open(page(["p5"]));
  const before = asked.length;
  const presses = [feed.reload(), feed.reload(), feed.reload()];
  assert.equal(asked.length, before + 1);
  await last().fail();
  await Promise.all(presses);
  assert.ok(feed.state.error);
  void feed.reload();
  void feed.reload();
  assert.equal(asked.length, before + 2);
  await last().give(page(["p8"], { revision: 6 }));
  assert.deepEqual([ids(), feed.state.revision, feed.state.error], [["p8"], 6, null]);
});

test("feed: no later page is asked for while the first one is on its way", async () => {
  const { feed, open, asked } = world();
  await open(page(["p5"]));
  void feed.reload();
  const before = asked.length;
  void feed.more();
  void feed.look();
  assert.equal(asked.length, before);
});

test("feed: a higher revision loads the page again at the top, and says so further down", async () => {
  const { feed, w, open, look, ids, last } = world();
  await open(page(["p5", "p4"]));
  w.top = false;
  await look(newest(["p6", "p5"], 4));
  assert.deepEqual([ids(), feed.state.notice], [["p5", "p4"], { kind: "changed" }]);
  w.top = true;
  await look(newest(["p6", "p5"], 4));
  assert.equal(last().what, "page first");
  await last().give(page(["p6", "p5"], { revision: 4 }));
  assert.deepEqual([ids(), feed.state.notice], [["p6", "p5"], null]);
});

test("feed: a partial first page is asked for again until it is whole", async () => {
  const { feed, w, open, look, ids, last } = world();
  await open(page(["p5"], { partial: true, missing: "popular-accounts" }));
  await look(page(["p6", "p5"], { partial: true, missing: "popular-accounts" }));
  assert.equal(last().what, "page first");
  assert.deepEqual([ids(), feed.state.partial, feed.state.notice], [["p5"], true, null], "nothing moves for half an answer");
  w.top = false;
  await look(page(["p7", "p5"]));
  assert.deepEqual([ids(), feed.state.notice], [["p5"], { kind: "changed" }]);
  w.top = true;
  await look(page(["p7", "p5"]));
  assert.deepEqual([ids(), feed.state.partial, feed.state.notice], [["p7", "p5"], false, null]);
  await look(newest(["p7", "p5"]));
  assert.equal(last().what, "newest");
});

test("feed: partial and nothing stored is never the end", async () => {
  const { feed, open, ids, last } = world();
  await open(page(["p5", "p4"]));
  void feed.more();
  await last().give(page(["p3"], { partial: true, missing: "older-posts" }));
  void feed.more();
  await last().give(page([], { partial: true, missing: "older-posts" }));
  assert.deepEqual([feed.state.tail, feed.state.gapAfter], ["missing", "p4"]);
  void feed.tryAgain();
  assert.equal(last().what, "page p4", "from where the first gap may be");
  await last().give(page(["p3.5", "p3", "p2"], { nextCursor: null }));
  assert.deepEqual([ids(), feed.state.tail, feed.state.gapAfter], [["p5", "p4", "p3.5", "p3", "p2"], "end", null]);
});

test("feed: a later page that was partial is offered again once nothing is missing any more", async () => {
  const { feed, w, open, look, last } = world();
  await open(page(["p5", "p4"]));
  void feed.more();
  await last().give(page(["p3"], { partial: true, missing: "popular-accounts" }));
  w.top = false;
  await look(newest(["p5", "p4", "p3"], 3, true));
  assert.equal(feed.state.notice, null);
  await look(newest(["p5", "p4", "p3"]));
  assert.deepEqual(feed.state.notice, { kind: "changed" });
});

test("feed: not answering keeps what is there; opening asks again by itself", async () => {
  const { feed, open, look, ids, last, asked } = world();
  void feed.look();
  await last().fail();
  assert.deepEqual([feed.state.opened, (feed.state.error as ApiError).code], [false, "posts-unavailable"]);
  await look(page(["p5"]));
  assert.deepEqual([ids(), feed.state.error], [["p5"], null]);
  void feed.more();
  await last().fail();
  assert.deepEqual([ids(), feed.state.tail], [["p5"], "failed"]);
  const before = asked.length;
  void feed.more();
  assert.equal(asked.length, before, "scrolling about doesn't ask again and again");
  void feed.tryAgain();
  await last().give(page(["p4"]));
  void feed.look();
  await last().fail();
  assert.deepEqual([ids(), feed.state.error, feed.state.notice], [["p5", "p4"], null, null], "a failed look changes nothing");
  void feed.reload();
  await last().fail();
  assert.ok(feed.state.error);
  assert.deepEqual(ids(), ["p5", "p4"]);
  await open(page(["p6", "p5"]));
  assert.deepEqual([ids(), feed.state.error], [["p6", "p5"], null], "a reload that failed is done as soon as it can be");
});

test("feed: whether the reader is at the top counts when the answer comes, not when it was asked for", async () => {
  const { feed, w, open, ids, last, asked } = world();
  await open(page(["p5", "p4"]));
  void feed.look();
  await last().give(newest(["p6", "p5"], 4));
  assert.equal(last().what, "page first");
  w.top = false; // scrolled on meanwhile
  void feed.more();
  assert.equal(last().what, "page p4", "and older posts aren't kept waiting");
  await last().give(page(["p3"]));
  await asked.at(-2)!.give(page(["p6", "p5"], { revision: 4 }));
  assert.deepEqual([ids(), feed.state.notice], [["p5", "p4", "p3"], { kind: "changed" }]);
});

test("feed: three looks in a row without an answer say so, and the next answer ends it", async () => {
  const { feed, open, look, last, ids } = world();
  await open(page(["p5"]));
  const fails = async () => {
    void feed.look();
    await last().fail();
  };
  await fails();
  await fails();
  await look(newest(["p5"]));
  await fails();
  await fails();
  assert.equal(feed.state.away, false, "never three in a row");
  await fails();
  assert.deepEqual([feed.state.away, ids(), feed.state.error], [true, ["p5"], null]);
  void feed.more();
  await last().give(page(["p4"]));
  assert.equal(feed.state.away, false, "any answer");
});

test("feed: after an outage it says what is true: new posts, or a change", async () => {
  for (const [revision, notice] of [[3, { kind: "new", count: 1, more: false }], [4, { kind: "changed" }]] as const) {
    const { feed, w, open, look, last } = world();
    await open(page(["p5", "p4"]));
    w.top = false;
    void feed.reload();
    await last().fail();
    assert.ok(feed.state.error);
    await look(page(["p6", "p5"], { revision }));
    assert.deepEqual([feed.state.error, feed.state.notice], [null, notice]);
    await look(newest(["p6", "p5"], revision));
    assert.deepEqual(feed.state.notice, notice, "and it stays that");
  }
});

// ── Unfollowing ──

const person = (id: string, followedByMe: boolean) => ({ id, name: id, followers: 1, following: 0, popular: false, followedByMe });

test("unfollow: their posts go from the moment it is answered, in every later page and from what is new", async () => {
  const { feed, w, open, look, ids, last } = world();
  await open(page(["p9:dan", "p8", "p7:dan"]));
  await look(newest(["p99:dan", "p98", "p9:dan", "p8"]));
  assert.equal((feed.state.notice as { count: number }).count, 2);
  let answer!: (p: unknown) => void;
  const done = w.circle.change("dan", false, () => new Promise((r) => (answer = r as never)));
  await settle();
  assert.deepEqual(ids(), ["p9", "p8", "p7"], "not before the answer");
  answer(person("dan", false));
  await done;
  assert.deepEqual([ids(), feed.state.notice], [["p8"], { kind: "new", count: 1, more: false }]);
  void feed.more();
  await last().give(page(["p6:dan", "p5"]));
  assert.deepEqual(ids(), ["p8", "p5"]);
  await look(newest(["p99:dan", "p8"]));
  assert.equal(feed.state.notice, null);
  void feed.reload();
  await last().give(page(["p99:dan", "p98", "p8"]));
  assert.deepEqual(ids(), ["p98", "p8"], "the stored feed may not be cleared out yet");
  await w.circle.change("dan", true, async () => person("dan", true));
  assert.deepEqual(ids(), ["p99", "p98", "p8"]);
});

test("unfollow: one that failed hides nobody, unless it turns out to have been done", async () => {
  const { w, open, ids } = world();
  await open(page(["p9:dan", "p8"]));
  const before = w.circle.asking();
  await assert.rejects(w.circle.change("dan", false, async () => {
    throw new ApiError(0);
  }));
  assert.deepEqual(ids(), ["p9", "p8"]);
  w.circle.heard([person("dan", false)], before);
  assert.deepEqual(ids(), ["p9", "p8"], "an answer from before says nothing");
  w.circle.heard([person("dan", false)], w.circle.asking());
  assert.deepEqual(ids(), ["p8"]);
});

/** Dan unfollowed here, and the feed loaded with it. */
async function withoutDan() {
  const all = world();
  await all.open(page(["p9:dan", "p8", "p7:dan", "p6"]));
  await all.w.circle.change("dan", false, async () => person("dan", false));
  assert.deepEqual(all.ids(), ["p8", "p6"]);
  return all;
}

test("followed again elsewhere: shown again when the revision has gone up, without a reload", async () => {
  const { look, ids, last, feed } = await withoutDan();
  void feed.look();
  await last().give(newest(["p9:dan", "p8"], 4));
  await last().give(page(["p9:dan", "p8", "p7:dan", "p6"], { revision: 4 }));
  assert.equal(last().what, "person dan");
  assert.deepEqual(ids(), ["p8", "p6"], "until it is known");
  await last().give(person("dan", true));
  assert.deepEqual(ids(), ["p9", "p8", "p7", "p6"]);
  await look(newest(["p9:dan", "p8"], 4));
  assert.equal(last().what, "newest", "and it was asked once");
});

test("followed again elsewhere: further down nothing moves, and pressing the notice shows them", async () => {
  const { w, look, ids, last, feed } = await withoutDan();
  w.top = false;
  await look(newest(["p9:dan", "p8"], 4));
  assert.deepEqual([feed.state.notice, ids()], [{ kind: "changed" }, ["p8", "p6"]]);
  void feed.reload();
  await last().give(page(["p9:dan", "p8", "p7:dan", "p6"], { revision: 4 }));
  // Scrolled on before the answer about Dan.
  await last().give(person("dan", true));
  assert.deepEqual([feed.state.notice, ids()], [{ kind: "changed" }, ["p8", "p6"]]);
  await look(newest(["p9:dan", "p8"], 4));
  assert.deepEqual(feed.state.notice, { kind: "changed" }, "it stays said");
  w.top = true; // back up, without a press
  await look(newest(["p9:dan", "p8"], 4));
  assert.equal(last().what, "page first");
  await last().give(page(["p9:dan", "p8", "p7:dan", "p6"], { revision: 4 }));
  assert.deepEqual([feed.state.notice, ids()], [null, ["p9", "p8", "p7", "p6"]]);
});

test("unfollowed here: the revision of that very unfollow, and posts that are still stored, bring nobody back", async () => {
  const { look, ids, last, feed, asked } = await withoutDan();
  void feed.look();
  await last().give(newest(["p9:dan", "p8"], 4));
  await last().give(page(["p9:dan", "p8"], { revision: 4 }));
  await last().give(person("dan", false));
  assert.deepEqual(ids(), ["p8"]);
  const before = asked.length;
  await look(newest(["p9:dan", "p8"], 4));
  assert.equal(asked.length, before + 1, "nobody is asked again while the revision stays");
  assert.equal(feed.state.notice, null);
});

test("unfollowed here again while the answer about them was on its way: it says nothing any more", async () => {
  const { w: { circle }, ids } = await withoutDan();
  let answer!: (p: unknown) => void;
  const asking = circle.followedAgain(() => new Promise((r) => (answer = r as never)));
  await circle.change("dan", true, async () => person("dan", true));
  await circle.change("dan", false, async () => person("dan", false));
  answer(person("dan", true));
  (await asking)?.();
  await settle();
  assert.deepEqual(ids(), ["p8", "p6"]);
});

test("followed again elsewhere while follow-service is away: asked again once it answers, not before", async () => {
  const { look, ids, last, feed, asked } = await withoutDan();
  void feed.look();
  await last().give(newest(["p9:dan", "p8"], 4));
  await last().give(page(["p9:dan", "p8"], { revision: 4 }));
  await last().fail();
  const before = asked.length;
  await look(newest(["p9:dan", "p8"], 4, true));
  assert.equal(asked.length, before + 1, "partial: follow-service isn't there");
  await look(newest(["p9:dan", "p8"], 4));
  assert.equal(last().what, "person dan");
  await last().give(person("dan", true));
  assert.deepEqual(ids(), ["p9", "p8"]);
});

test("people: an answer asked for before a follow doesn't undo it on the page", async () => {
  const circle = new Circle();
  const early = circle.asking();
  await circle.change("dan", true, async () => person("dan", true));
  circle.heard([person("dan", false), person("ben", false)], early);
  assert.deepEqual([circle.person("dan")?.followedByMe, circle.person("ben")?.followedByMe], [true, false]);
  circle.heard([person("dan", false)], circle.asking());
  assert.equal(circle.person("dan")?.followedByMe, false);
});
