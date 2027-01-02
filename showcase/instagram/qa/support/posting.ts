import { randomUUID } from "node:crypto";
import { openSync, readSync, closeSync } from "node:fs";
import type { Person } from "./api.ts";
import { PART, partsOf, type TestFile } from "./files.ts";
import { raw } from "./raw.ts";
import { by, named } from "./wait.ts";

// Posting through the API, as the page does it (contracts/drafts.md): The Gallery, and what has to be there before a journey.

export interface Draft {
  id: string;
  status: "uploading" | "finishing" | "uploaded" | "processing" | "posted" | "refused";
  caption: string;
  upload: { parts: number; stored: number } | null;
  refusal: { reason: string; text: string } | null;
  postId: string | null;
  version: number;
}
export interface Posting {
  by: Person;
  caption: string;
  draft: string;
  /** The moment before it was announced. */
  at: number;
}

export async function announce(by: Person, file: TestFile, caption: string, key: string = randomUUID()) {
  return by.call("POST", "/api/drafts", { kind: file.kind, caption, sizeBytes: file.bytes, fingerprint: file.fingerprint }, { headers: { "Idempotency-Key": key } });
}
/** These parts of the file, to the upload door, each reported. */
export async function sendParts(by: Person, draft: string, file: TestFile, parts: number[]) {
  const { items } = await by.json("POST", `/api/drafts/${draft}/addresses`, { fingerprint: file.fingerprint, parts });
  const from = openSync(file.path, "r");
  try {
    for (const { part, url } of items as { part: number; url: string }[]) {
      const bytes = Buffer.alloc(Math.min(PART, file.bytes - (part - 1) * PART));
      readSync(from, bytes, 0, bytes.length, (part - 1) * PART);
      const { status, headers } = await raw(url, { method: "PUT", body: bytes, seconds: 60 });
      if (status !== 200) throw new Error(`part ${part} of ${draft}: the upload door says ${status}`);
      await by.json("PUT", `/api/drafts/${draft}/parts/${part}`, { etag: headers.etag });
    }
  } finally {
    closeSync(from);
  }
}
/** Hears of every draft as soon as it is announced, so that one that breaks off can be taken back. */
export type Remember = (by: Person, draft: string) => void;
/** Sent off, whole. What becomes of it: becomes(). */
export async function post(by: Person, file: TestFile, caption: string, remember: Remember): Promise<Posting> {
  const at = Date.now();
  const answer = await announce(by, file, caption);
  if (answer.status !== 201) throw new Error(`${by.id}: announcing -> ${answer.status} ${answer.body?.code ?? ""}`);
  remember(by, answer.body.id);
  await sendParts(by, answer.body.id, file, Array.from({ length: partsOf(file.bytes) }, (_, i) => i + 1));
  await by.json("POST", `/api/drafts/${answer.body.id}/finish`);
  return { by, caption, draft: answer.body.id, at };
}

export const draftNow = (by: Person, draft: string) => by.json<Draft>("GET", `/api/drafts/${draft}`);
/** Until the draft has this status; that it ended otherwise is noticed at once. Returns it with the moment it was first seen so. */
export async function becomes(person: Person, draft: string, status: "processing" | "posted" | "refused", deadline: number, what = `${person.id}'s draft is ${status}`): Promise<Draft & { seen: number }> {
  let other: Draft | undefined;
  const found = await by(deadline, what, async () => {
    const now = await draftNow(person, draft);
    if (now.status === status) return { ...now, seen: Date.now() };
    if (["posted", "refused"].includes(now.status)) return { ...(other = now), seen: 0 };
  }, 100);
  if (other) throw new Error(`${what}: no, it is ${other.status}${other.refusal ? `: ${other.refusal.reason}` : ""}`);
  return found;
}
/** Several posts of one person with one file, ten at a time (nobody may have more unfinished uploads), each with its own caption. Their ids, in the order of the captions. */
export async function postAll(person: Person, file: TestFile, captions: string[], remember: Remember): Promise<string[]> {
  const ids: string[] = [];
  for (let from = 0; from < captions.length; from += 10) {
    // All of them have ended, one way or the other, before anybody hears that one broke off: what it leaves is then complete.
    const sent = (await Promise.allSettled(captions.slice(from, from + 10).map((caption) => post(person, file, caption, remember)))).map((s) => {
      if (s.status === "rejected") throw s.reason;
      return s.value;
    });
    for (const { draft } of sent) ids.push((await becomes(person, draft, "posted", Date.now() + 120_000)).postId!);
  }
  return ids;
}

export interface FeedPost {
  id: string;
  authorId: string;
  caption: string;
  kind: "photo" | "video";
  width: number;
  height: number;
  pictures: { width: number; height: number; webpUrl: string; jpegUrl: string }[];
  video: { playlistUrl: string; seconds: number } | null;
}
export interface Feed {
  items: FeedPost[];
  nextCursor: string | null;
  partial: boolean;
  missing: string | null;
  source: "stored" | "built";
  revision: number;
}
/** Answers that were `partial`, and weren't any more when the same was asked again. */
export const partials = { gone: 0 };
/**
 * ACCEPTANCE.md, "Through the API": GET /api/feed, all pages. A page that is partial isn't all of it. One may be, whenever a neighbour was too slow for
 * a moment (contracts/feeds.md): then all of it is asked for again, and only if it lasts for 5 s that is an error.
 */
export async function wholeFeed(person: Person, limit = 50): Promise<FeedPost[]> {
  const until = Date.now() + 5000;
  for (let again = 0; ; again++) {
    const all = await allPages(person, limit);
    if (Array.isArray(all)) {
      partials.gone += again;
      return all;
    }
    if (Date.now() > until) throw new Error(`${person.id}'s feed is partial, and still is after 5 s: ${all.missing}`);
    await named(Date.now() + 250);
  }
}
async function allPages(person: Person, limit: number): Promise<FeedPost[] | { missing: string | null }> {
  const items: FeedPost[] = [];
  for (let cursor: string | null = null, pages = 0; ; pages++) {
    const page: Feed = await person.json("GET", `/api/feed?limit=${limit}${cursor ? `&cursor=${cursor}` : ""}`);
    if (page.partial) return { missing: page.missing };
    items.push(...page.items);
    if (!page.nextCursor) return items;
    if (page.nextCursor === cursor || pages > 200) throw new Error(`${person.id}'s feed has no end`);
    cursor = page.nextCursor;
  }
}
/** Takes back what broke off; the drafts that are still on their way. */
export async function takeBack(drafts: { by: Person; id: string }[]): Promise<Draft[]> {
  const open: Draft[] = [];
  for (const { by, id } of drafts) {
    const now = await draftNow(by, id).catch((e) => (/404/.test(e.message) ? null : Promise.reject(e)));
    if (now?.status === "uploading") await by.call("DELETE", `/api/drafts/${id}`);
    else if (now && !["posted", "refused"].includes(now.status)) open.push(now);
  }
  return open;
}
