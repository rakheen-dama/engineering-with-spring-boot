import assert from "node:assert/strict";
import { test } from "node:test";
import type { Post, PostsPage } from "../../src/app/types.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { Composing } from "../../src/logic/composing.ts";
import { PostsOf } from "../../src/logic/postsOf.ts";

// What is kept while its screen isn't there.

const settle = async () => {
  for (let i = 0; i < 10; i++) await Promise.resolve();
};

test("new post: file and caption stay until it is announced, and what went wrong stays with them", async () => {
  const started: [File, string][] = [];
  let answer: { ok: () => void; no: (e: unknown) => void };
  const c = new Composing((file, caption) => (started.push([file, caption]), new Promise((ok, no) => (answer = { ok, no }))));
  const file = new File(["x"], "a.jpg");
  c.choose(file);
  c.write("Words");
  const first = c.post();
  void c.post();
  assert.deepEqual([started.length, c.state.busy], [1, true], "one press at a time");
  answer!.no(new ApiError(503, { code: "storage-unavailable" }));
  assert.equal(await first, false);
  assert.deepEqual([c.state.file, c.state.caption, c.state.busy, (c.state.error as ApiError).code], [file, "Words", false, "storage-unavailable"]);
  const second = c.post();
  assert.equal(c.state.error, null);
  answer!.ok();
  assert.equal(await second, true);
  assert.deepEqual(c.state, { file: null, caption: "", busy: false, error: null });
});

const page = (ids: string[], nextCursor: string | null, total: number | null = null): PostsPage => ({ items: ids.map((id) => ({ id }) as Post), nextCursor, total, facts: [] });

test("a profile: page by page, and asked again it keeps what it had", async () => {
  const asked: (string | null)[] = [];
  let answer: (p: PostsPage) => void = () => {};
  let fail: (e: unknown) => void = () => {};
  const posts = new PostsOf((cursor) => (asked.push(cursor), new Promise((ok, no) => ([answer, fail] = [ok, no]))));
  const ids = () => posts.state.items.map((p) => p.id);
  void posts.look(false);
  answer(page(["p9", "p8"], "p8", 4));
  await settle();
  void posts.more();
  void posts.more();
  assert.deepEqual(asked, [null, "p8"]);
  fail(new ApiError(503));
  await settle();
  void posts.more();
  assert.deepEqual([asked.length, ids()], [2, ["p9", "p8"]], "a failure isn't asked about again by scrolling");
  void posts.more(true);
  answer(page(["p7", "p6"], null));
  await settle();
  assert.deepEqual([ids(), posts.state.cursor, posts.state.total], [["p9", "p8", "p7", "p6"], null, 4]);

  void posts.look(false);
  assert.equal(ids().length, 4);
  answer(page(["pa", "p9"], "p9", 5));
  await settle();
  assert.deepEqual([ids(), posts.state.cursor, posts.state.total], [["pa", "p9", "p8", "p7", "p6"], null, 5]);

  void posts.look(false);
  answer(page(["pz", "py"], "py", 50));
  await settle();
  assert.deepEqual([ids(), posts.state.cursor], [["pz", "py"], "py"], "too many new ones to know what is between");
});
