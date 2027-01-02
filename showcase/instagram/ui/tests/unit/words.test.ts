import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import type { Draft, Post, Steps } from "../../src/app/types.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { DraftBook } from "../../src/logic/draftBook.ts";
import { said as draftSays, wantsSteps } from "../../src/logic/draftWords.ts";
import { Fetched } from "../../src/logic/fetched.ts";
import { ago, bytes, madeAt } from "../../src/logic/format.ts";
import { screenOf } from "../../src/logic/address.ts";
import { frame, srcSet } from "../../src/logic/picture.ts";
import { sizeOf } from "../../src/logic/pictureSize.ts";
import { kindOf, whatsWrong } from "../../src/logic/uploadPlan.ts";

const example = <T,>(name: string): T => JSON.parse(readFileSync(new URL(`../../../contracts/examples/${name}.json`, import.meta.url), "utf8"));

// ── Drafts ──

const draft = (id: string, version: number, more: Partial<Draft> = {}) => ({ id, version, status: "uploading", createdAt: `2027-01-02T09:00:0${id}.000Z`, ...more }) as Draft;

test("drafts: of two answers the higher version is right", () => {
  const book = new DraftBook();
  book.heard(draft("1", 5, { status: "processing" }));
  book.listed([draft("1", 4), draft("2", 1)], book.asking());
  assert.deepEqual(book.all().map((d) => [d.id, d.version]), [["2", 1], ["1", 5]], "newest first");
});

test("drafts: a list that is a moment behind neither loses a new one nor brings a discarded one back", () => {
  const book = new DraftBook();
  const early = book.asking();
  book.heard(draft("1", 2));
  book.listed([], early);
  assert.equal(book.all().length, 1, "asked before it was announced");
  book.gone("1");
  book.listed([draft("1", 2)], book.asking());
  assert.equal(book.all().length, 0);
  book.heard(draft("3", 2));
  book.listed([], book.asking());
  assert.equal(book.all().length, 1, "the index may be behind: once is no news");
  book.listed([], book.asking());
  assert.equal(book.all().length, 0);
});

test("drafts: each status in plain words", () => {
  const says = (d: Partial<Draft>, steps: Steps | null = null, error: unknown = null) => draftSays({ kind: "video", upload: null, refusal: null, ...d } as Draft, steps, error);
  assert.match(says({ status: "uploading", upload: { parts: 8, stored: 4 } }), /4 of 8 parts/);
  assert.doesNotMatch(says({ status: "uploading", upload: { parts: 8, stored: 4 } }), /stopped/i, "it may be on its way from another tab");
  assert.match(says({ status: "processing" }, example<Steps>("steps")), /12 of 45 pieces/);
  assert.match(says({ status: "processing" }, example<Steps>("steps-trouble")), /isn't answering/);
  assert.equal(says({ status: "uploaded" }, null, new ApiError(502, { code: "upstream-unavailable" })), "Uploaded. We'll go on as soon as processing is back.");
  assert.equal(says({ status: "processing" }, null, new ApiError(503, { code: "temporal-unavailable" })), "Uploaded. We'll go on as soon as processing is back.");
  assert.doesNotMatch(says({ status: "uploaded" }, null, new ApiError(404, { code: "not-found" })), /is back/);
  assert.equal(says({ status: "refused", refusal: { reason: "too-long", text: "This video is longer than 90 seconds." } }), "This video is longer than 90 seconds.");
});

test("drafts: a video's steps are asked for; a photo's only if it takes long", () => {
  const d = (kind: "photo" | "video", status: Draft["status"]) => ({ kind, status }) as Draft;
  assert.deepEqual([wantsSteps(d("video", "processing"), 0), wantsSteps(d("video", "posted"), 0), wantsSteps(d("video", "uploading"), 0)], [true, false, false]);
  assert.deepEqual([wantsSteps(d("photo", "uploaded"), 1000), wantsSteps(d("photo", "uploaded"), 9000)], [false, true]);
});

// ── Before posting ──

test("new post: what is checked before anything is sent", () => {
  const limits = { photoBytes: 8 * 2 ** 20, videoBytes: 200 * 2 ** 20, videoSeconds: 90, captionCharacters: 2000, uploads: 10 };
  const f = (name: string, type: string, size = 10) => ({ name, type, size });
  assert.equal(kindOf(f("a.jpg", "image/jpeg")), "photo");
  assert.equal(kindOf(f("a.HEIC", "")), "photo");
  assert.equal(kindOf(f("a.mkv", "")), "video");
  assert.equal(kindOf(f("a.ts", "video/mp2t")), "video");
  assert.equal(kindOf(f("a.pdf", "application/pdf")), null);
  assert.deepEqual(whatsWrong(f("a.jpg", "image/jpeg"), "", limits), {});
  assert.match(whatsWrong(f("a.jpg", "image/jpeg", 8 * 2 ** 20 + 1), "", limits).file!, /larger than 8 MB/);
  assert.match(whatsWrong(f("a.mp4", "video/mp4", 200 * 2 ** 20 + 1), "", limits).file!, /larger than 200 MB/);
  assert.match(whatsWrong(f("a.jpg", "image/jpeg", 0), "", limits).file!, /empty/);
  assert.match(whatsWrong(null, "", limits).file!, /Choose/);
  assert.match(whatsWrong(f("a.pdf", "application/pdf"), "", limits).file!, /photo or a video/);
  assert.match(whatsWrong(f("a.jpg", "image/jpeg"), "x".repeat(2003), limits).caption!, /2,003/);
  assert.deepEqual(whatsWrong(f("a.jpg", "image/jpeg"), "😀".repeat(2000), limits), {}, "an emoji is one character, as for post-service");
  assert.match(whatsWrong(f("a.jpg", "image/jpeg"), "😀".repeat(2001), limits).caption!, /2,001/);
  assert.deepEqual(whatsWrong(f("a.jpg", "image/jpeg", 9e9), "x".repeat(2000) + "  ", null), {}, "without the limits the service decides");
});

test("new post: a picture's size is read from its first bytes, never by decoding it", async () => {
  const png = new Uint8Array(33);
  png.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 0x4e, 0x20, 0, 0, 0x4e, 0x20]);
  assert.deepEqual(await sizeOf(new Blob([png])), { width: 20000, height: 20000 });
  const jpeg = [0xff, 0xd8, 0xff, 0xe1, 0, 6, 1, 2, 3, 4, 0xff, 0xc2, 0, 17, 8, 0x0b, 0xb8, 0x0f, 0xa0, 3, 0, 0, 0];
  assert.deepEqual(await sizeOf(new Blob([new Uint8Array(jpeg)])), { width: 4000, height: 3000 });
  assert.equal(await sizeOf(new Blob(["this is only text, whatever its name says"])), null);
  assert.equal(await sizeOf(new Blob([])), null);
});

// ── Pictures ──

test("picture: every width is offered, in both kinds", () => {
  const post = example<Post>("post-photo");
  assert.match(srcSet(post.pictures, "webpUrl"), /\/320\.webp 320w, .*\/640\.webp 640w, .*\/1080\.webp 1080w$/);
  assert.match(srcSet(post.pictures, "jpegUrl"), /\/320\.jpg 320w/);
});

test("picture: its room is kept by its own proportions, within reason", () => {
  assert.equal(frame({ width: 1080, height: 810 }), 1080 / 810);
  assert.equal(frame({ width: 1080, height: 1440 }), 0.75);
  assert.equal(frame({ width: 1000, height: 16000 }), 2 / 3);
  assert.equal(frame({ width: 1080, height: 6 }), 3);
});

test("behind the scenes: which file the browser chose, its bytes, and whether the edge had it", () => {
  const seen = new Fetched();
  const entry = (file: string, transferSize: number, desc?: string) => ({ name: `http://localhost:31140/media/68b01820-e322-8411-a35b-786c75cc72bc/${file}`, transferSize, encodedBodySize: 48_200, serverTiming: desc ? [{ name: "edge", description: desc }] : [] });
  seen.add(entry("640.webp", 48_500, "HIT"));
  assert.deepEqual(seen.facts().map((f) => f.text), ["The browser chose 640.webp: 47.1 kB, from the edge (HIT)"]);
  seen.add(entry("640.webp", 0));
  assert.deepEqual(seen.facts().map((f) => f.text), ["The browser chose 640.webp: 47.1 kB, from its own cache"]);
  seen.add(entry("master.m3u8", 500, "HIT"));
  seen.add(entry("480p/00000.m4s", 48_500, "MISS"));
  seen.add(entry("480p/00001.m4s", 48_500, "HIT"));
  seen.add({ name: "http://localhost:31100/api/feed", transferSize: 1, encodedBodySize: 1, serverTiming: [] });
  assert.deepEqual(seen.facts().map((f) => f.text), ["Video in 480p: 2 pieces, 94.1 kB, 1 from the edge's cache, 1 from storage", "The browser chose 640.webp: 47.1 kB, from its own cache"]);
  assert.ok(!JSON.stringify(seen.facts()).includes("68b01820"), "no draft's id");
});

test("words: when", () => {
  const post = example<Post>("post-photo");
  assert.ok(Math.abs(madeAt(post.id) - Date.parse(post.createdAt)) < 24 * 3600_000, "its id says when it was made");
  const now = Date.parse("2027-01-02T12:00:00Z");
  assert.deepEqual(["2027-01-02T11:59:40Z", "2027-01-02T11:59:00Z", "2027-01-02T09:30:00Z", "2026-12-31T11:00:00Z", "2026-12-20T12:00:00Z"].map((t) => ago(t, now)), ["just now", "1 minute ago", "2 hours ago", "2 days ago", "20 December 2026"]);
});

test("words: sizes, and where an address leads", () => {
  assert.deepEqual([bytes(900), bytes(48_200), bytes(40_000_000)], ["900 bytes", "47.1 kB", "38.1 MB"]);
  assert.deepEqual(screenOf("/"), { name: "feed" });
  assert.deepEqual(screenOf("/people/the-gallery/"), { name: "profile", id: "the-gallery" });
  assert.deepEqual(screenOf("/posts/01a2d5ac-3c16-7b1e-9f02-5d8c1a7e4f31"), { name: "post", id: "01a2d5ac-3c16-7b1e-9f02-5d8c1a7e4f31" });
  assert.deepEqual([screenOf("/people").name, screenOf("/new").name, screenOf("/drafts").name], ["people", "new", "drafts"]);
  for (const nowhere of ["/people/../x", "/posts/x/y", "/else", "/people/A%20B"]) assert.equal(screenOf(nowhere).name, "nowhere", nowhere);
});
