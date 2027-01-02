// A small Halfstop after contracts/, all in memory: so that the journeys can be tried without the app, and be shown to fail when one thing is
// broken. Not the app, and no model for it: what takes the app 5 s takes a second here.
//   node checks/fake/app.ts <port> [what is broken, by commas]      QA_UI=<a folder with the built page, instead of the fake's own>
// The edge listens on port + 100, the upload door on port + 200, DynamoDB on port + 300.
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { existsSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { extname, join, normalize } from "node:path";
import { PROJECT } from "../../support/env.ts";
import { SERVICES, SETUP } from "../../support/infra.ts";
import { make, type Made } from "./media.ts";

const port = Number(process.argv[2]);
const [EDGE, DOOR] = [`http://localhost:${port + 100}`, `http://localhost:${port + 200}`];
const breaks = new Set((process.argv[3] ?? "").split(",").filter(Boolean));
const broken = (what: string) => breaks.has(what);
const PART = 5 * 1024 * 1024;

const NAMES: Record<string, string> = { ana: "Ana", ben: "Ben", cleo: "Cleo", dan: "Dan", "the-gallery": "The Gallery" };
interface Draft {
  id: string; owner: string; key: string; kind: "photo" | "video"; caption: string; size: number; fingerprint: string; status: string; parts: Map<number, Buffer>; reported: Set<number>;
  created: number; refusal: { reason: string; text: string } | null; post: string | null; version: number; upload: string; done: number; total: number; made?: Made;
}
interface Post { id: string; author: string; caption: string; kind: "photo" | "video"; draft: string; made: Made; at: number }
interface Reader { seen: boolean; revision: number; entries: Map<string, string>; popular?: { at: number; revision: number; who: string[] } }

const drafts = new Map<string, Draft>();
const posts = new Map<string, Post>();
const fanOuts = new Map<string, { copies: number; popular: boolean }>();
const readers = new Map<string, Reader>();
const follows = new Map<string, Set<string>>([...Object.keys(NAMES), ...Array.from({ length: 60 }, (_, i) => `fan-${String(i + 1).padStart(2, "0")}`)].map((p) => [p, new Set(p.startsWith("fan") && !broken("few-fans") ? ["the-gallery"] : [])]));
const media = new Map<string, Map<string, Buffer>>();
const cached = new Set<string>();
const doorLog: object[] = [];

// ── Containers ──
const down = new Set<string>();
const started = new Map(SERVICES.map((s) => [s, Date.now() - 60_000]));
/** Services with a second copy that runs (exploratory/copies.ts): while it does, the first may be down. */
const second = new Set<string>();
const backAgain = new Set<string>();
const stoppedPolitely = new Set<string>();
let setupAt = Date.now() - 50_000;
let partsTaken = 0;
const up = (service: string, after = 1500) => second.has(service) || !down.has(service) && Date.now() - started.get(service)! >= after;
const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
/** Work of a service: waits while it is down. */
const when = async (service: string) => {
  while (!up(service)) await wait(50);
};

class Problem extends Error {
  status: number;
  code: string;
  more: object;
  constructor(status: number, code: string, detail = "", more = {}) {
    super(detail);
    [this.status, this.code, this.more] = [status, code, more];
  }
}
const notFound = () => new Problem(404, "not-found", "There is nothing here.");
const reader = (who: string) => readers.get(who) ?? readers.set(who, { seen: false, revision: 0, entries: new Map() }).get(who)!;
const followersOf = (who: string) => [...follows].filter(([, f]) => f.has(who)).map(([p]) => p);
const isPopular = (who: string) => who === "the-gallery" && !broken("few-fans");
const desc = (ids: Iterable<string>) => [...ids].sort().reverse();
const postsBy = (authors: string[]) => desc([...posts.values()].filter((p) => authors.includes(p.author)).map((p) => p.id));

// ── post-service ──
function uuid7(at: number): string {
  const bytes = randomBytes(16);
  bytes.writeUIntBE(at, 0, 6);
  bytes[6] = 0x70 | (bytes[6] & 15);
  bytes[8] = 0x80 | (bytes[8] & 63);
  return asUuid(bytes);
}
const asUuid = (b: Buffer) => b.toString("hex", 0, 16).replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, "$1-$2-$3-$4-$5");
function draftId(who: string, key: string) {
  const bytes = createHash("sha256").update(`${who}\n${key}`).digest();
  bytes[6] = 0x80 | (bytes[6] & 15);
  bytes[8] = 0x80 | (bytes[8] & 63);
  return asUuid(bytes);
}
const iso = (at: number) => new Date(at).toISOString();
const partsOf = (d: Draft) => Math.ceil(d.size / PART);
const viewOf = (d: Draft) => ({
  id: d.id, kind: d.kind, status: d.status, caption: d.caption, sizeBytes: d.size, createdAt: iso(d.created), upload: d.status === "uploading" ? { parts: partsOf(d), stored: d.reported.size } : null,
  refusal: d.refusal, postId: d.post, version: d.version, facts: [],
});
const move = (d: Draft, status: string) => {
  d.status = status;
  d.version++;
};
function postView(p: Post) {
  const at = (file: string) => `${EDGE}/media/${p.draft}/${file}`;
  return {
    id: p.id, authorId: p.author, caption: broken("no-caption") ? "" : p.caption, kind: p.kind, createdAt: iso(p.at), width: p.made.width, height: p.made.height, preview: p.made.preview,
    pictures: p.made.pictures.map(({ width, height }) => ({ width, height, webpUrl: at(`${width}.webp`), jpegUrl: at(`${width}.jpg`) })),
    video: p.kind === "video" ? { playlistUrl: at("master.m3u8"), seconds: p.made.seconds, sound: true, qualities: [{ name: "240p", width: 426, height: 240, bitsPerSecond: 900000 }] } : null,
  };
}
function write(d: Draft, made: Made): Post {
  const at = broken("video-below") ? d.created : Date.now();
  const post: Post = { id: uuid7(at), author: d.owner, caption: d.caption, kind: d.kind, draft: d.id, made, at };
  posts.set(post.id, post);
  fanOut(post);
  return post;
}

// ── processing-service: one slot for photos, one for videos ──
const slots: Record<string, Promise<unknown>> = { photo: Promise.resolve(), video: Promise.resolve() };
function process_(d: Draft) {
  if (broken("temporal-loses") && down.has("temporal")) return;
  slots[d.kind] = Promise.all([slots[d.kind], wait(1000)]).then(() => run(d)).catch((e) => console.error(e));
}
async function run(d: Draft) {
  while (!up("temporal", 300)) await wait(50);
  await when("processing-service");
  if (d.status === "uploaded") move(d, "processing");
  const file = Buffer.concat([...d.parts].sort(([a], [b]) => a - b).map(([, bytes]) => bytes));
  const how = {
    ...(broken("lying") ? { turn: "not" as const } : broken("upside-down") ? { turn: "wrong" as const } : {}), ...(broken("gps-left") && file.includes("Exif") ? { exifIn: "640.jpg" } : {}),
    ...(broken("exif-in-webp") && file.includes("Exif") ? { exifIn: "1080.webp" } : {}), ...(broken("film-cut") && d.kind === "video" ? { cut: true } : {}), ...(broken("text-passes") ? { takesText: true } : {}), ...(broken("heic-unsaid") ? { heicUnsaid: true } : {}),
  };
  const made = await make(file, d.kind, how);
  if ("reason" in made) {
    if (broken("refused-slow") && d.kind === "video") await wait(62_000);
    await wait(300);
    if (broken("refused-published")) media.set(d.id, new Map([["320.webp", Buffer.from("x")]]));
    d.refusal = broken("huge-not-a-photo") && made.reason === "picture-too-large" ? { reason: "not-a-photo", text: "This isn't a photo we can read." } : made;
    return move(d, "refused");
  }
  if (broken("good-waits") && d.caption.includes("a good one")) await wait(32_000);
  if (broken("slow-photo") && d.kind === "photo") await wait(15_000);
  d.made = made;
  if (broken("original-left") && file.includes("Exif")) made.files.set("original.jpg", file);
  if (broken("one-file-more") && d.kind === "photo") made.files.set("240.jpg", made.files.get("320.jpg")!);
  if (d.kind === "video") {
    if (broken("playlist-early")) media.set(d.id, made.files);
    if (broken("video-early")) posts.set(d.id, { id: uuid7(Date.now()), author: d.owner, caption: d.caption, kind: "video", draft: d.id, made, at: Date.now() });
    if (broken("video-early")) for (const p of followersOf(d.owner)) reader(p).entries.set(d.id, d.owner);
    d.total = made.seconds > 30 ? 45 : 6;
    while (d.done < d.total) {
      await when("processing-service");
      await wait(broken("no-hurry") ? 5 : 300);
      if (!up("processing-service") && broken("video-lost")) return;
      if (up("processing-service")) d.done++;
    }
  } else await wait(150);
  await when("processing-service");
  media.set(d.id, made.files);
  await when("post-service");
  const crashed = started.get("processing-service")! > d.created;
  d.post = write(d, made).id;
  if (broken("two-posts") && crashed) write(d, made);
  move(d, "posted");
}

// ── feed-service's worker: one message after the other, each at its time ──
/** Who doesn't follow whom any more. */
const left = new Set<string>();
const queue: { at: number; work: () => void }[] = [];
const soon = (ms: number, work: () => void) => void queue.push({ at: Date.now() + ms, work });
setInterval(() => {
  if (broken("sqs-loses") && down.has("sqs")) queue.length = 0;
  if (broken("message-lost") && down.has("feed-worker")) queue.length = 0;
  if (!up("feed-worker") || !up("follow-service") || !up("sqs", 300)) return;
  for (const message of queue.filter((m) => m.at <= Date.now())) {
    queue.splice(queue.indexOf(message), 1);
    message.work();
  }
}, 50);
function fanOut({ id, author }: Post) {
  const late = broken("slow-gallery") && author === "the-gallery" ? 20_000 : 200;
  soon(late, () => {
    const popular = isPopular(author) && !broken("copies-popular");
    const to = popular ? [] : Object.keys(NAMES).filter((p) => (reader(p).seen && (follows.get(p)!.has(author) || (broken("comes-back") && left.has(`${p} ${author}`)))) || (broken("one-more-copy") && p === "dan"));
    for (const p of to) reader(p).entries.set(id, author);
    fanOuts.set(id, { copies: to.length, popular: isPopular(author) });
  });
}
function changed(who: string, author: string, now: boolean) {
  soon(broken("slow-backfill") ? 11_000 : broken("by-message") && !now ? 2200 : 1500, () => {
    const r = reader(who);
    if (!r.seen) return;
    if (broken("by-message") ? now : follows.get(who)!.has(author)) {
      if (!isPopular(author) && !broken("no-backfill") && !broken("no-backfill-built")) for (const id of postsBy([author]).slice(broken("back-without-new") && author === "dan" && postsBy([author]).length > 30 ? 1 : 0, 200)) r.entries.set(id, author);
    } else if (!broken("never-cleared") && !broken("never-cleared-built")) for (const [id, by] of r.entries) if (by === author) r.entries.delete(id);
    r.revision++;
  });
}

// ── feed-service's api ──
function popularOf(who: string): string[] | null {
  const r = reader(who);
  if (r.popular && r.popular.at > Date.now() - 5000 && r.popular.revision === r.revision) return r.popular.who;
  if (!up("follow-service")) return null;
  const found = [...follows.get(who)!].filter(isPopular);
  r.popular = { at: Date.now(), revision: r.revision, who: found };
  return found;
}
let wasPartial = false;
let wholeFeeds = 0;
let scrolls = 0;
let asked = 0;
function feedIds(who: string, limit: number, cursor: string | null) {
  const r = reader(who);
  const popular = popularOf(who);
  const galleries = broken("slow-gallery") ? postsBy(popular ?? []).filter((id) => posts.get(id)!.at < Date.now() - 20_000) : postsBy(popular ?? []);
  let ids = desc(new Set([...r.entries.keys(), ...galleries]));
  if (broken("gallery-last")) ids = [...ids.filter((id) => posts.get(id)?.author !== "the-gallery"), ...ids.filter((id) => posts.get(id)?.author === "the-gallery")];
  if (broken("offset-pages") && cursor) ids = ids.slice(Number(BigInt(`0x${cursor.slice(-6)}`)));
  else if (cursor) ids = ids.filter((id) => id < cursor).slice(broken("skips-one") ? 1 : 0);
  // As in the real one (contracts/feeds.md, "A page", 8): a page that what is stored doesn't fill is built from whom they follow now. That hides wrong rows.
  if ((broken("never-cleared-built") || broken("no-backfill-built")) && popular && ids.length <= limit) ids = postsBy([...follows.get(who)!]).filter((id) => !cursor || id < cursor);
  wasPartial ||= popular === null;
  const partial = popular === null || (broken("partial-stays") && wasPartial);
  if (backAgain.has("follow-service") && popular && broken("loses-some")) ids = ids.filter((_, i) => i < 1 || i > 5);
  if (backAgain.has("follow-service") && popular && broken("loses-last") && !cursor && ids.length <= 50) ids = ids.slice(0, -1);
  const items = ids.slice(0, limit);
  const offset = broken("offset-pages") ? `00000000-0000-7000-8000-${((cursor ? Number(BigInt(`0x${cursor.slice(-6)}`)) : 0) + items.length).toString(16).padStart(12, "0")}` : items.at(-1);
  return { items, revision: r.revision, partial, next: items.length && (partial || ids.length > limit) ? offset! : null };
}
async function feed(who: string, limit: number, cursor: string | null) {
  const r = reader(who);
  if (!r.seen) {
    r.seen = true;
    for (const id of postsBy([...follows.get(who)!].filter((a) => !isPopular(a)))) r.entries.set(id, posts.get(id)!.author);
  }
  const page = feedIds(who, limit, cursor);
  const { items, revision } = page;
  // A scroll that goes on for ever, once the first ones have gone well.
  const next = broken("stuck-cursor") && limit === 20 && cursor && page.next && ++scrolls > 5 ? cursor : page.next;
  // Only the looks at all pages ask for 50 at a time.
  if (limit === 50) wholeFeeds++;
  const partial = page.partial || (limit === 50 && ((broken("one-partial") && wholeFeeds === 30) || (broken("partial-lasts") && wholeFeeds >= 30)));
  if ((partial && broken("slow-partial")) || (broken("slow-whole") && down.has("follow-service"))) await wait(1300);
  const shown = partial && broken("partial-empty") ? [] : items;
  return { items: shown.filter((id) => posts.has(id)).map((id) => postView(posts.get(id)!)), nextCursor: next, partial: partial && !broken("partial-unsaid"), missing: partial ? "popular-accounts" : null, source: "stored", revision, facts: [] };
}

// ── The API ──
const health = () => {
  const services = Object.fromEntries(["gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service"].map((s) => [s, up(s) && !(["post-service", "follow-service", "feed-api", "feed-worker"].includes(s) && !up("dynamodb")) && !(s === "processing-service" && !up("temporal", 300)) ? "UP" : "DOWN"]));
  return { status: Object.values(services).every((s) => s === "UP") ? "UP" : "DEGRADED", services };
};
const person = (id: string, me: string) => ({ id, name: NAMES[id], followers: followersOf(id).length, following: follows.get(id)!.size, popular: isPopular(id), followedByMe: follows.get(me)!.has(id) });
const need = (service: string) => {
  if (!up(service)) throw new Problem(502, "upstream-unavailable", "A part of Halfstop can't be reached.", { service });
};
const needStores = (...stores: string[]) => {
  for (const s of stores) if (!up(s, 300)) throw new Problem(broken("says-500") ? 500 : 503, s === "rustfs" ? "storage-unavailable" : "database-unavailable");
};

async function api(method: string, url: URL, headers: IncomingMessage["headers"], body: any): Promise<[number, any]> {
  const [, , area, id, what, n] = url.pathname.split("/");
  if (area === "meta") return [200, { app: "instagram", name: "Halfstop", environment: "local", jaegerUrl: "http://localhost:31130", temporalUrl: "http://localhost:31127", lessonUrl: "https://example.org", apiDocs: "/swagger-ui.html", demo: true, people: Object.entries(NAMES).map(([id, name]) => ({ id, name })) }];
  if (area === "system") return [200, health()];
  const forged = broken("forged-header") && headers["x-user-id"];
  const who = String(forged || (headers["x-acting-as"] ?? ""));
  if (!who) throw new Problem(401, "not-signed-in");
  if (!/^[a-z][a-z0-9-]{1,31}$/.test(who)) throw new Problem(401, "not-signed-in");
  if (!NAMES[who]) throw new Problem(401, "person-unknown");
  const limit = Number(url.searchParams.get("limit") ?? 20);
  if (!(limit >= 1 && limit <= 50)) throw new Problem(400, "invalid-request", "", { errors: [{ field: "limit", message: "1 to 50" }] });
  const cursor = url.searchParams.get("cursor");

  if (area === "people" && what === "posts") {
    need("post-service");
    needStores("dynamodb");
    const ids = postsBy([id]).filter((p) => !cursor || p < cursor);
    return [200, { items: ids.slice(0, limit).map((p) => postView(posts.get(p)!)), nextCursor: ids.length > limit ? ids[limit - 1] : null, total: cursor ? null : ids.length, facts: [] }];
  }
  if (area === "people") {
    need("follow-service");
    needStores("dynamodb");
    if (!id) return [200, { items: Object.keys(NAMES).sort().map((p) => person(p, who)) }];
    if (!NAMES[id]) throw notFound();
    if (what === "follow") {
      const mine = follows.get(who)!;
      const before = mine.has(id);
      if (method === "PUT") mine.add(id);
      if (method === "DELETE") mine.delete(id);
      if (before && !mine.has(id)) left.add(`${who} ${id}`);
      if (mine.has(id) !== before) changed(who, id, mine.has(id));
    }
    return [200, person(id, who)];
  }
  if (area === "feed" || what === "copies") {
    need("feed-api");
    needStores("dynamodb");
    if (what === "copies") {
      const f = fanOuts.get(id);
      return [200, { copies: f?.copies ?? 0, parts: f ? 1 : 0, popular: f?.popular ?? false, facts: [] }];
    }
    if (id === "newest") {
      const { items, revision, partial } = feedIds(who, 20, null);
      return [200, { items: items.map((p) => ({ postId: p, authorId: posts.get(p)?.author ?? "ben" })), revision, partial: partial && !broken("partial-unsaid") }];
    }
    if (!up("post-service")) throw new Problem(503, "posts-unavailable");
    if (broken("needs-redis") && ["redis-1", "redis-2", "redis-3"].some((r) => down.has(r))) throw new Problem(503, "posts-unavailable");
    if (broken("sometimes-busy") && ++asked % 50 === 0) throw new Problem(503, "busy");
    await wait(Number(process.env.QA_FEED_MS ?? 0)); // the real app took about 0.25 s
    return [200, await feed(who, limit, cursor)];
  }
  if (what === "steps") {
    need("processing-service");
    if (!up("temporal", 300)) throw new Problem(503, "temporal-unavailable");
    const d = drafts.get(id);
    if (!d || d.owner !== who || ["uploading", "finishing", "uploaded"].includes(d.status)) throw notFound();
    return [200, { step: d.status === "posted" ? "finished" : "making", pieces: d.total ? { total: d.total, done: d.done, tries: d.done } : null, trouble: null, facts: [] }];
  }
  need("post-service");
  needStores("dynamodb");
  if (area === "posts") {
    const p = posts.get(id) ?? (broken("draft-is-post") ? [...posts.values()].at(-1) : undefined);
    if (!p) throw notFound();
    return [200, { ...postView(p), facts: [] }];
  }
  if (area !== "drafts") throw notFound();
  if (!id && method === "GET") return [200, { limits: { photoBytes: 8 << 20, videoBytes: 200 << 20, videoSeconds: 90, captionCharacters: 2000, uploads: 10 }, items: [...drafts.values()].filter((d) => d.owner === who && d.status !== "discarded").reverse().slice(0, 50).map(viewOf) }];
  if (!id) return announce(who, String(headers["idempotency-key"] ?? ""), body);
  const d = drafts.get(id);
  if (!d || (d.owner !== who && !broken("anybodys-draft")) || d.status === "discarded") throw notFound();
  if (!what && method === "GET") return [200, viewOf(d)];
  if (!what) {
    if (!["uploading", "refused"].includes(d.status)) throw new Problem(409, "draft-finished");
    move(d, "discarded");
    return [204, undefined];
  }
  if (what === "finish") {
    const answer = finish(d);
    while (broken("no-hurry") && !d.post && !d.refusal) await wait(20); // everything is done before anybody could break it off
    return answer;
  }
  if (d.status !== "uploading") throw new Problem(409, "draft-finished");
  if (what === "addresses") {
    if (body.fingerprint !== d.fingerprint) throw new Problem(409, "different-file");
    return [200, { items: body.parts.map((part: number) => ({ part, url: `${DOOR}/halfstop/uploads/${d.id}?partNumber=${part}&uploadId=${d.upload}&X-Amz-Signature=fake` })), expiresAt: iso(Date.now() + 3_600_000) }];
  }
  needStores("rustfs");
  if (what === "upload") {
    const all = Array.from({ length: partsOf(d) }, (_, i) => i + 1);
    return [200, { draftId: d.id, sizeBytes: d.size, fingerprint: d.fingerprint, partBytes: PART, parts: all.length, stored: all.filter((p) => d.parts.has(p)), missing: all.filter((p) => !d.parts.has(p)) }];
  }
  if (!d.parts.has(Number(n))) throw new Problem(409, "part-not-stored");
  d.reported.add(Number(n));
  d.version++;
  return [200, { part: Number(n), stored: d.reported.size, parts: partsOf(d) }];
}
function announce(who: string, key: string, { kind, caption, sizeBytes, fingerprint }: any): [number, any] {
  if (!/^[A-Za-z0-9_-]{16,64}$/.test(key)) throw new Problem(400, "invalid-request", "", { errors: [{ field: "Idempotency-Key", message: "needed" }] });
  if (sizeBytes > (kind === "photo" ? 8 : 200) << 20) throw new Problem(400, "invalid-request", "", { errors: [{ field: "sizeBytes", message: "at most 8 MB" }] });
  if (broken("post-needs-follow")) need("follow-service");
  needStores("rustfs");
  const id = broken("race-doubles") ? randomUUID() : draftId(who, key);
  const there = drafts.get(id);
  if (there) return [200, viewOf(there)];
  if ([...drafts.values()].filter((d) => d.owner === who && d.status === "uploading").length >= 10) throw new Problem(409, "too-many-drafts");
  const d: Draft = { id, owner: who, key, kind, caption: caption.trim(), size: sizeBytes, fingerprint, status: "uploading", parts: new Map(), reported: new Set(), created: Date.now(), refusal: null, post: null, version: 1, upload: randomUUID(), done: 0, total: 0 };
  drafts.set(id, d);
  return [201, viewOf(d)];
}
function finish(d: Draft): [number, any] {
  if (d.status !== "uploading") {
    if (broken("finish-409")) throw new Problem(409, "draft-finished");
    if (broken("finish-doubles") && d.made) setTimeout(() => write(d, d.made!), 3000);
    return [202, { ...viewOf(d), ...(broken("other-post-id") ? { postId: randomUUID() } : {}) }];
  }
  needStores("rustfs");
  const missing = Array.from({ length: partsOf(d) }, (_, i) => i + 1).filter((p) => !d.parts.has(p));
  if (missing.length) throw new Problem(409, "parts-missing", "", { missing });
  move(d, "uploaded");
  process_(d);
  return [202, viewOf(d)];
}

// ── What docker would be asked ──
function docker(args: string[]): string {
  const [verb] = args;
  const serviceOf = (c: string) => [...SERVICES, ...SETUP].find((s) => c === `${PROJECT}-${s}-1`) ?? [...SERVICES].find((s) => c.startsWith(`${PROJECT}-${s}-`))!;
  const begin = (s: string) => {
    if (!down.has(s)) return; // it runs already
    down.delete(s);
    backAgain.add(s);
    started.set(s, Date.now());
  };
  if (verb === "run.sh") {
    for (const s of SERVICES) if (s !== "gateway") args[1] === "down" ? down.add(s) : begin(s);
    if (args[1] === "up") setupAt = Date.now(); // compose makes it anew
    return "";
  }
  const two = /-((?:post|follow)-service|feed-(?:api|worker))-2$/.exec(args.find((a) => /-2$/.test(a)) ?? "")?.[1];
  if (two && (verb === "compose" || verb === "start")) second.add(two);
  if (two && (verb === "rm" || verb === "kill")) second.delete(two);
  if (verb === "compose" || verb === "rm") return "";
  if (args.includes("wget")) return '{"status":"UP"}';
  if (two && verb === "inspect" && args[2].includes("ExitCode")) return "137";
  if (two) return String(second.has(two));
  // Somebody's leftover made from processing-service's image has the project's label, too, but no number.
  if (verb === "ps") return args.includes(`label=com.docker.compose.project=${PROJECT}`) ? [...[...SERVICES, ...SETUP].map((s) => `${PROJECT}-${s}-1`), ...(args.includes("label=com.docker.compose.container-number") ? [] : ["rp-leftover"])].join("\n") : "";
  if (verb === "inspect" && args[2].includes("RestartCount")) return args.slice(3).map((c) => {
    if (c === "rp-leftover") return `/${c}\texited\t\t0\t${iso(setupAt)}\t1`;
    const s = serviceOf(c);
    if (SETUP.includes(s)) return `/${c}\texited\t\t0\t${iso(setupAt)}\t0`;
    const crashed = broken("crashes-quietly") && s === "post-service" && posts.size > 0 ? 1 : 0;
    return `/${c}\t${down.has(s) ? "exited" : "running"}\t${/dynamodb|sqs|redis|rustfs|temporal/.test(s) ? (broken("sqs-unhealthy") && s === "sqs" ? "unhealthy" : "healthy") : ""}\t${crashed}\t${iso(started.get(s)! + crashed)}\t${down.has(s) ? (stoppedPolitely.has(s) ? 143 : 137) : 0}`;
  }).join("\n");
  if (verb === "inspect" && args[2].includes("ExitCode")) return !stoppedPolitely.has(serviceOf(args.at(-1)!)) ? "137" : "143";
  if (verb === "inspect") return String(!down.has(serviceOf(args.at(-1)!)));
  if (verb === "kill" || verb === "stop") {
    const s = serviceOf(args.at(-1)!);
    down.add(s);
    if (verb === "stop" || broken("ends-politely")) stoppedPolitely.add(s);
    else stoppedPolitely.delete(s);
    return "";
  }
  if (verb === "start") return begin(serviceOf(args.at(-1)!)), "";
  if (verb === "logs") return args.at(-1) === `${PROJECT}-edge-1` ? doorLog.map((l) => JSON.stringify(l)).join("\n") : "";
  if (verb === "exec" && args[2] === `${PROJECT}-rustfs-1`) {
    const [, folder, draft] = /^(\w+)\/([0-9a-f-]+)\/$/.exec(args.at(-1)!)!;
    const d = drafts.get(draft);
    const names = [...(folder === "media" ? (media.get(draft)?.keys() ?? []) : [])];
    if (folder === "media" && d && d.status === "processing") for (let i = 0; i < d.done; i++) names.push(`${["720p", "480p", "240p"][i % 3]}/${String(Math.floor(i / 3)).padStart(5, "0")}.m4s`);
    return `<ListBucketResult><IsTruncated>false</IsTruncated>${names.map((name) => `<Contents><Key>${folder}/${draft}/${name}</Key></Contents>`).join("")}</ListBucketResult>`;
  }
  throw new Error(`the fake has no answer to docker ${args.join(" ").slice(0, 100)}`);
}

// ── DynamoDB ──
function rows(key: string, table: string): Record<string, string>[] {
  const all: Record<string, () => Record<string, string>[]> = {
    "feedservice feed-entries": () => [...readers].flatMap(([user_id, r]) => desc(r.entries.keys()).filter((id) => !broken("rows-late") || posts.get(id)!.at < Date.now() - 6000).map((post_id) => ({ user_id, post_id, author_id: r.entries.get(post_id)! }))),
    "postservice posts": () => [...posts.values()].map((p) => ({ post_id: p.id, author_id: p.author, caption: p.caption, draft_id: p.draft })),
    "postservice drafts": () => [...drafts.values()].map((d) => ({ draft_id: d.id, owner_id: d.owner, draft_status: d.status, caption: d.caption })),
  };
  const found = all[`${key} ${table}`];
  if (!found) throw new Error(`${key} has no table ${table}`);
  return found();
}
function dynamodb(headers: IncomingMessage["headers"], body: any) {
  const key = /Credential=(\w+)\//.exec(headers.authorization ?? "")![1];
  const [, name, value] = /^(#?\w+) = (:\w+)$/.exec(body.KeyConditionExpression ?? body.FilterExpression)!;
  const attribute = body.ExpressionAttributeNames?.[name] ?? name;
  const found = rows(key, body.TableName).filter((r) => r[attribute] === body.ExpressionAttributeValues[value].S);
  return { Items: found.map((r) => Object.fromEntries(Object.entries(r).map(([k, v]) => [k, { S: v }]))) };
}

// ── The five servers ──
const TYPES: Record<string, string> = { ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml", ".woff2": "font/woff2", ".webp": "image/webp", ".jpg": "image/jpeg", ".m3u8": "application/vnd.apple.mpegurl", ".m4s": "video/mp4", ".mp4": "video/mp4" };
/** A file of the built page; any other address is the page. */
function built(folder: string, path: string): [string, Buffer] {
  const file = join(folder, normalize(path));
  if (path !== "/" && existsSync(file) && statSync(file).isFile()) return [TYPES[extname(file)] ?? "application/octet-stream", readFileSync(file)];
  return ["text/html", readFileSync(join(folder, "index.html"))];
}
function serve(at: number, answer: (request: IncomingMessage, response: ServerResponse, url: URL, body: Buffer | null) => unknown) {
  createServer((request, response) => {
    const url = new URL(request.url!, `http://localhost:${at}`);
    const parts: Buffer[] = [];
    request.on("data", (d) => parts.push(d)).on("end", () => answer(request, response, url, Buffer.concat(parts))).on("error", () => answer(request, response, url, null));
  }).listen(at, "127.0.0.1");
}
const json = (response: ServerResponse, status: number, body: unknown, type = "application/json") => void response.writeHead(status, { "Content-Type": type, "Cache-Control": "no-store", "X-Trace-Id": randomBytes(16).toString("hex") }).end(body === undefined ? undefined : JSON.stringify(body));

serve(port + 100, (request, response, url) => {
  const [, folder, draft, ...rest] = url.pathname.split("/");
  const name = rest.join("/");
  const file = folder === "media" && up("edge") ? media.get(draft)?.get(name) : undefined;
  const key = `${draft}/${name}`;
  const cache = cached.has(key) && !broken("no-cache") ? "HIT" : "MISS";
  const headers = { "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "X-Cache-Status", "Timing-Allow-Origin": "*", "X-Cache-Status": cache, "Server-Timing": `edge;desc="${cache}"` };
  if (request.method !== "GET" && request.method !== "HEAD") return response.writeHead(403, headers).end();
  if (!file || (cache === "MISS" && !up("rustfs", 300))) return response.writeHead(file ? 502 : 404, headers).end();
  cached.add(key);
  const range = /^bytes=(\d+)-(\d*)$/.exec(request.headers.range ?? "");
  const [from, to] = range ? [Number(range[1]), Math.min(file.length - 1, Number(range[2] || file.length - 1))] : [0, file.length - 1];
  response.writeHead(range ? 206 : 200, { ...headers, "Content-Type": TYPES[extname(name)], "Cache-Control": "public, max-age=31536000, immutable", "Content-Length": to - from + 1, "Accept-Ranges": "bytes", ...(range ? { "Content-Range": `bytes ${from}-${to}/${file.length}` } : {}) });
  response.end(file.subarray(from, to + 1));
});

serve(port + 200, (request, response, url, body) => {
  const draft = url.pathname.split("/").at(-1)!;
  const part = url.searchParams.get("partNumber");
  const headers = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "PUT", "Access-Control-Allow-Headers": "content-type", "Access-Control-Expose-Headers": "ETag" };
  const d = drafts.get(draft);
  const status = body === null ? 400 : request.method === "OPTIONS" ? 204 : request.method !== "PUT" || !url.searchParams.get("X-Amz-Signature") ? 403 : !up("rustfs", 300) || (broken("door-breaks") && ++partsTaken > 15) ? 502 : d?.status === "uploading" ? 200 : 404;
  doorLog.push({ time: iso(Date.now()), at: "upload-door", method: request.method, status, draft, part: part ?? "", bytes: body?.length ?? 0 });
  if (status === 200) d!.parts.set(Number(part), body!);
  response.writeHead(status, { ...headers, ...(status === 200 ? { ETag: `"${createHash("md5").update(body!).digest("hex")}"` } : {}) }).end();
});

serve(port + 300, (request, response, _, body) => {
  if (!up("dynamodb", 300)) return request.socket.destroy();
  try {
    json(response, 200, dynamodb(request.headers, JSON.parse(body!.toString())));
  } catch (e) {
    json(response, 400, { message: String(e) });
  }
});

const own = readFileSync(`${import.meta.dirname}/page.html`, "utf8").replace("[/*breaks*/]", JSON.stringify([...breaks]));
serve(port, async (request, response, url, bytes) => {
  if (bytes === null) return;
  if (url.pathname === "/__left") return json(response, 200, [...drafts.values()].filter((d) => d.status === "uploading").map((d) => d.caption));
  if (url.pathname === "/__docker") {
    try {
      return json(response, 200, { out: docker(JSON.parse(bytes.toString()).args) });
    } catch (e) {
      return json(response, 200, { error: String(e) });
    }
  }
  if (broken("dots-lead-nowhere") && /\.\.|;|%2e/i.test(request.url!)) return json(response, 404, { status: 404, code: "not-found" }, "application/problem+json");
  if (/\.\.|;|\/\/|%2e/i.test(request.url!.split("?")[0])) return json(response, 400, { status: 400, code: "path-not-plain" }, "application/problem+json");
  if (!url.pathname.startsWith("/api")) {
    const [type, file] = process.env.QA_UI ? built(process.env.QA_UI, url.pathname) : ["text/html", own];
    return response.writeHead(200, { "Content-Type": type, "Cache-Control": "no-cache" }).end(file);
  }
  try {
    json(response, ...(await api(request.method!, url, request.headers, bytes.length && url.pathname !== "/api/drafts/thumbnail" ? JSON.parse(bytes.toString()) : null)));
  } catch (e) {
    if (!(e instanceof Problem)) console.error(e);
    const p = e instanceof Problem ? e : new Problem(500, "unexpected");
    json(response, p.status, { title: p.code, status: p.status, code: p.code, detail: p.message, ...p.more }, "application/problem+json");
  }
});
console.log(`fake Halfstop on ${port}${breaks.size ? `, broken: ${[...breaks].join(", ")}` : ""}`);
