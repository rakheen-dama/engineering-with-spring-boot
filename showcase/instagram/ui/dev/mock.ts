// Halfstop without Halfstop: the gateway's API, the upload door and the edge, each on an address of its own as in the real app,
// in memory. For building the page and its browser tests; nothing in src/ imports this, so it is never in the bundle.
// Follows ../contracts; contract.ts checks every request and answer against the API's description.
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { createReadStream, existsSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import path from "node:path";
import type { Draft, DraftStatus, Fact, FeedPage, Kind, Person, Post, Steps } from "../src/app/types.ts";
import { operation } from "./contract.ts";
import { MEDIA, media } from "./media.ts";

const DIST = path.resolve(import.meta.dirname, "../dist");
const PART = 5 * 1024 * 1024;
export const PEOPLE = [{ id: "ana", name: "Ana" }, { id: "ben", name: "Ben" }, { id: "cleo", name: "Cleo" }, { id: "dan", name: "Dan" }, { id: "the-gallery", name: "The Gallery" }];
const POPULAR = "the-gallery";
const TEXTS: Record<string, [status: number, text: string]> = {
  "not-signed-in": [401, "Choose who you are first."], "person-unknown": [401, "Nobody has this name here."], "not-found": [404, "There is nothing here."],
  "too-many-drafts": [409, "You have 10 unfinished uploads. Finish or discard one first."], "different-file": [409, "This isn't the same file."], "part-not-stored": [409, "This part didn't arrive whole. Send it again."],
  "parts-missing": [409, "Some parts haven't arrived yet."], "draft-finished": [409, "This upload is finished already."], "invalid-request": [400, "Something in the request is not right."],
  unexpected: [500, "Something went wrong on our side."], "upstream-unavailable": [502, "A part of Halfstop can't be reached."], busy: [503, "Too much at once. Try again shortly."],
  "database-unavailable": [503, "The database isn't answering. Try again shortly."], "storage-unavailable": [503, "Storage isn't answering. Try again shortly."], "posts-unavailable": [503, "The posts can't be loaded right now."],
  "temporal-unavailable": [503, "Processing isn't answering. Try again shortly."], "upstream-timeout": [504, "A part of Halfstop took too long."],
};
const REFUSALS: Record<string, string> = {
  "not-a-photo": "This isn't a photo we can read. JPEG, PNG and WebP work, without animation.", "too-long": "This video is longer than 90 seconds.", "picture-too-large": "This photo is too large: 50 megapixels and 16,000 pixels on a side at most.",
};
const iso = (ms: number) => new Date(ms).toISOString();
const fact = (key: string, text: string): Fact => ({ key, text });

class Refused extends Error {
  readonly code: string;
  readonly more: object;
  constructor(code: string, more: object = {}) {
    super(code);
    this.code = code;
    this.more = more;
  }
}

interface MockPost { id: string; author: string; caption: string; media: string; folder: string; at: number }
export interface MockDraft {
  id: string; owner: string; kind: Kind; caption: string; sizeBytes: number; fingerprint: string; createdAt: number; status: DraftStatus | "discarded"; version: number; announced: string; refusal: string | null; postId: string | null; requests: number;
  parts: Map<number, { etag: string; bytes: number; reported: boolean }>; step: Steps["step"]; pieces: { total: number; done: number; tries: number } | null; waited: number; media: string;
}
type Instead = { code: string; more?: object } | "lost" | "late" | undefined;
export interface ApiCall { method: string; path: string; query: string; status: number; person: string | null; body: any; key: string | null; at: number }

export class Mock {
  posts: MockPost[] = [];
  drafts = new Map<string, MockDraft>();
  /** Whom each follows, as follow-service has it. */
  follows = new Map<string, Set<string>>(PEOPLE.map((p) => [p.id, new Set<string>()]));
  /** And as their stored feed has it: `lagMs` later. */
  private stored = new Map<string, Set<string>>(PEOPLE.map((p) => [p.id, new Set<string>()]));
  revisions = new Map<string, number>();
  lagMs = 300;
  /** What is away. Change it while it runs. */
  down = { post: false, follow: false, feed: false, processing: false, database: false, storage: false, edge: false };
  demo = true;
  limits = { photoBytes: 8 * 2 ** 20, videoBytes: 200 * 2 ** 20, videoSeconds: 90, captionCharacters: 2000 as const, uploads: 10 as const };
  /** What the next file turns out to be; a reason instead of a post. */
  nextPhoto = "harbour";
  nextVideo = "ferry";
  nextRefusal: string | null = null;
  /** One step of a run takes this long; a video's piece a quarter of it. */
  stepMs = 400;
  /** Answers instead of the mock, never answers ("late"), or loses the answer ("lost": it was done). */
  instead: ((call: { method: string; path: string; person: string | null; body: any }) => Instead) | null = null;
  /** A call waits here before anything is done with it (or, if it says "after", before it is answered). */
  before: ((call: { method: string; path: string; person: string | null }) => Promise<void> | undefined) | null = null;
  after: ((call: { method: string; path: string; person: string | null }) => Promise<void> | undefined) | null = null;
  atTheDoor: ((part: { draft: string; part: number }) => number | "lost" | undefined) | null = null;
  /** The door takes nothing more of a part until this is settled. */
  standstill: ((part: { draft: string; part: number }) => Promise<void> | undefined) | null = null;

  calls: ApiCall[] = [];
  parts: { draft: string; part: number; status: number; bytes: number }[] = [];
  files: { folder: string; file: string; status: number; cache: string }[] = [];
  /** Whatever didn't keep to the contract. The tests want this empty. */
  violations: string[] = [];
  origins = { app: "", door: "", edge: "" };
  private readonly cached = new Set<string>();
  private readonly servers: Server[] = [];
  private readonly clock = setInterval(() => this.process(50), 50);
  private signed = 0;
  private lastPostAt = 0;

  async start(ports: [number, number, number] = [0, 0, 0]) {
    const handlers = [this.app, this.door, this.edge];
    const names = ["app", "door", "edge"] as const;
    for (let i = 0; i < 3; i++) {
      const server = createServer((req, res) => void handlers[i].call(this, req, res, new URL(req.url!, "http://mock")).catch((e) => {
        this.violations.push(String(e?.stack ?? e));
        res.destroy();
      }));
      await new Promise<void>((resolve, reject) => server.once("error", reject).listen(ports[i], "127.0.0.1", resolve));
      this.servers.push(server);
      this.origins[names[i]] = `http://localhost:${(server.address() as AddressInfo).port}`;
    }
    return this;
  }

  async stop() {
    clearInterval(this.clock);
    for (const s of this.servers) {
      s.closeAllConnections();
      await new Promise((r) => s.close(r));
    }
  }

  // ── Making things without the page ──

  post(author: string, caption: string, scene = "harbour", when?: number): MockPost {
    const at = when ?? (this.lastPostAt = Math.max(Date.now(), this.lastPostAt + 1)); // ids of one millisecond have no order
    const hex = at.toString(16).padStart(12, "0") + "7" + randomBytes(10).toString("hex").slice(0, 3) + "8" + randomBytes(10).toString("hex").slice(0, 15);
    const id = `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
    const post = { id, author, caption, media: scene, folder: randomUUID(), at };
    this.posts.push(post);
    this.posts.sort((a, b) => (a.id < b.id ? 1 : -1));
    return post;
  }

  /** At once, in the stored feed too. */
  follow(reader: string, ...authors: string[]) {
    for (const a of authors) {
      this.follows.get(reader)!.add(a);
      this.stored.get(reader)!.add(a);
    }
  }

  private change(reader: string, author: string, follow: boolean) {
    const now = this.follows.get(reader)!;
    if (now.has(author) === follow) return;
    if (follow) now.add(author);
    else now.delete(author);
    setTimeout(() => {
      const stored = this.stored.get(reader)!;
      if (this.follows.get(reader)!.has(author)) stored.add(author);
      else stored.delete(author);
      this.revisions.set(reader, (this.revisions.get(reader) ?? 0) + 1);
    }, this.lagMs).unref();
  }

  draft(owner: string, about: Partial<MockDraft> = {}): MockDraft {
    const d: MockDraft = {
      id: randomUUID(), owner, kind: "video", caption: "", sizeBytes: 40_000_000, fingerprint: "0".repeat(64), createdAt: Date.now(), status: "uploading", version: 2, announced: "", refusal: null, postId: null, requests: 1, parts: new Map(),
      step: "waiting", pieces: null, waited: 0, media: about.kind === "photo" ? this.nextPhoto : this.nextVideo, ...about,
    };
    this.drafts.set(d.id, d);
    return d;
  }

  // ── Processing ──

  private process(ms: number) {
    for (const d of this.drafts.values()) {
      const away = this.down.storage || this.down.post || this.down.database;
      if (d.status === "finishing" && !away) this.move(d, "uploaded");
      if (this.down.processing || away || (d.status !== "uploaded" && d.status !== "processing")) continue;
      d.waited += ms;
      if (d.status === "uploaded") {
        if (d.waited >= this.stepMs) {
          this.move(d, "processing");
          d.step = d.kind === "video" ? "checking" : "making";
        }
        continue;
      }
      if (d.step === "making" && d.pieces) {
        while (d.waited >= this.stepMs / 4 && d.pieces.done < d.pieces.total) {
          d.waited -= this.stepMs / 4;
          d.pieces.done++;
          d.pieces.tries++;
        }
        if (d.pieces.done < d.pieces.total) continue;
        d.step = "publishing";
        d.waited = 0;
      }
      if (d.waited < this.stepMs) continue;
      d.waited = 0;
      if (d.refusal) this.move(d, "refused");
      else if (d.step === "checking") d.step = "cutting";
      else if (d.step === "cutting") {
        d.step = "making";
        d.pieces = { total: 45, done: 0, tries: 0 };
      } else {
        d.step = "finished";
        d.postId = this.post(d.owner, d.caption, d.media).id;
        this.move(d, "posted");
      }
    }
  }

  private move(d: MockDraft, status: MockDraft["status"]) {
    d.status = status;
    d.version++;
    d.waited = 0;
  }

  // ── The gateway: the page, its headers, and the API ──

  /** As contracts/README.md asks for it ("The page's needs from the gateway"), with this mock's addresses. */
  policy(page: string): string {
    const scripts = [...page.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(([, s]) => ` 'sha256-${createHash("sha256").update(s).digest("base64")}'`).join("");
    const { door, edge } = this.origins;
    return `default-src 'self'; script-src 'self'${scripts}; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: ${edge}; media-src blob: ${edge}; worker-src 'self' blob:; connect-src 'self' ${door} ${edge}; `
      + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";
  }

  private async app(req: IncomingMessage, res: ServerResponse, url: URL) {
    if (url.pathname.startsWith("/api/")) return this.api(req, res, url);
    const index = path.join(DIST, "index.html");
    const asked = path.join(DIST, path.normalize(decodeURIComponent(url.pathname)));
    const file = asked.startsWith(DIST) && existsSync(asked) && statSync(asked).isFile() ? asked : index;
    if (!existsSync(file)) return void res.writeHead(404).end("no dist: npm run build");
    const types: Record<string, string> = { ".html": "text/html;charset=UTF-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };
    res.writeHead(200, { "Content-Type": types[path.extname(file)] ?? "application/octet-stream", "Content-Security-Policy": this.policy(readFileSync(index, "utf8")), "X-Content-Type-Options": "nosniff", "Referrer-Policy": "no-referrer" });
    createReadStream(file).pipe(res);
  }

  private async api(req: IncomingMessage, res: ServerResponse, url: URL) {
    const method = req.method!;
    const raw = await read(req);
    if (!raw) return; // broke off halfway: nobody has asked for anything
    const body = raw.length ? JSON.parse(raw.toString()) : undefined;
    const person = typeof req.headers["x-acting-as"] === "string" ? req.headers["x-acting-as"] : null;
    const key = typeof req.headers["idempotency-key"] === "string" ? req.headers["idempotency-key"] : null;
    const op = operation(method, url.pathname);
    const call: ApiCall = { method, path: url.pathname, query: url.search, status: 0, person, body, key, at: Date.now() };
    this.calls.push(call);
    const about = { method, path: url.pathname, person, body };
    const answer = (status: number, value: unknown) => {
      call.status = status;
      const wrong = op?.answerWrong(status, value);
      if (wrong) this.violations.push(`${method} ${url.pathname} answered ${status}: ${wrong}`);
      res.writeHead(status, { "X-Trace-Id": randomUUID().replaceAll("-", ""), "Cache-Control": "no-store", ...(value === undefined ? {} : { "Content-Type": status >= 400 ? "application/problem+json" : "application/json" }), ...(status === 503 ? { "Retry-After": "1" } : {}) });
      res.end(value === undefined ? undefined : JSON.stringify(value));
    };
    try {
      await this.before?.(about);
      if (!op) throw new Refused("not-found");
      const instead = this.instead?.(about);
      if (instead === "late") return;
      if (instead && instead !== "lost") throw new Refused(instead.code, instead.more);
      if (op.role !== "anyone") {
        if (!person || !this.demo) throw new Refused("not-signed-in");
        if (!PEOPLE.some((p) => p.id === person)) throw new Refused("person-unknown");
      }
      const service = op.service;
      for (const [name, away] of [["post-service", this.down.post], ["follow-service", this.down.follow], ["feed-service", this.down.feed], ["processing-service", this.down.processing]] as const)
        if (service === name && away) throw new Refused("upstream-unavailable", { service: name });
      if (this.down.database && service !== "gateway" && service !== "processing-service") throw new Refused("database-unavailable");
      const wrong = op.requestWrong(body, url.searchParams) ?? op.keyWrong(key);
      if (wrong) {
        this.violations.push(`${method} ${url.pathname} was asked: ${wrong}`);
        throw new Refused("invalid-request", { errors: [{ field: "body", message: wrong }] });
      }
      const [status, value] = this.answerTo(method, op.template, url, person!, body, key);
      await this.after?.(about);
      if (instead === "lost") {
        // Breaks off after its first bytes. Before them Chrome would send the request again by itself, POST or not.
        res.writeHead(status, { "Content-Type": "application/json", "Content-Length": "1000" });
        return void res.write("{", () => res.destroy());
      }
      answer(status, value);
    } catch (e) {
      if (!(e instanceof Refused)) throw e;
      const [status, detail] = TEXTS[e.code];
      answer(status, { type: "about:blank", title: e.code, status, detail, code: e.code, ...e.more });
    }
  }

  private answerTo(method: string, template: string, url: URL, me: string, body: any, key: string | null): [number, unknown] {
    const id = url.pathname.split("/")[3];
    const limit = Number(url.searchParams.get("limit") ?? 20);
    const cursor = url.searchParams.get("cursor");
    switch (`${method} ${template}`) {
      case "GET /api/meta":
        return [200, { app: "instagram", name: "Halfstop", environment: "mock", jaegerUrl: "http://localhost:31130", temporalUrl: "http://localhost:31127/namespaces/default/workflows", lessonUrl: "https://github.com/", apiDocs: "/swagger-ui/index.html", demo: this.demo, people: this.demo ? PEOPLE : [] }];
      case "GET /api/system/health":
        return [200, { status: "UP", services: { gateway: "UP" } }];
      case "GET /api/people":
        return [200, { items: PEOPLE.map((p) => this.person(p.id, me)) }];
      case "GET /api/people/{personId}":
        return [200, this.person(id, me)];
      case "PUT /api/people/{personId}/follow":
      case "DELETE /api/people/{personId}/follow":
        this.person(id, me);
        if (id === me) throw new Refused("invalid-request", { errors: [{ field: "personId", message: "not oneself" }] });
        this.change(me, id, method === "PUT");
        return [200, this.person(id, me)];
      case "GET /api/people/{personId}/posts": {
        const all = this.posts.filter((p) => p.author === id);
        const items = all.filter((p) => !cursor || p.id < cursor);
        return [200, { items: items.slice(0, limit).map((p) => this.postFor(p)), nextCursor: items.length > limit ? items[limit - 1].id : null, total: cursor ? null : Math.min(1000, all.length), facts: [fact("cache", `Cache server 2 of 3: ${Math.min(limit, items.length)} posts found, 0 from DynamoDB`)] }];
      }
      case "GET /api/posts/{postId}": {
        const post = this.posts.find((p) => p.id === id);
        if (!post) throw new Refused("not-found");
        return [200, { ...this.postFor(post), facts: [fact("cache", "Cache server 2 of 3: 1 post found, 0 from DynamoDB")] }];
      }
      case "GET /api/posts/{postId}/copies": {
        const post = this.posts.find((p) => p.id === id);
        const popular = post?.author === POPULAR;
        const copies = popular ? 0 : [...this.follows.values()].filter((f) => post && f.has(post.author)).length;
        return [200, { copies, parts: post ? 1 : 0, popular, facts: post ? [fact("copied", popular ? "Popular account: copied to nobody, fetched on reading" : `Copied to ${copies} feed${copies === 1 ? "" : "s"}`)] : [] }];
      }
      case "GET /api/feed":
        return [200, this.feed(me, limit, cursor)];
      case "GET /api/feed/newest": {
        const { items, revision, partial } = this.feed(me, 20, null, true);
        return [200, { items: items.map((p) => ({ postId: p.id, authorId: p.authorId })), revision, partial }];
      }
      case "GET /api/drafts":
        return [200, { limits: this.limits, items: [...this.drafts.values()].filter((d) => d.owner === me && d.status !== "discarded").sort((a, b) => b.createdAt - a.createdAt).slice(0, 50).map((d) => this.draftFor(d)) }];
      case "POST /api/drafts": {
        const most = body.kind === "photo" ? this.limits.photoBytes : this.limits.videoBytes;
        if (body.sizeBytes > most) throw new Refused("invalid-request", { errors: [{ field: "sizeBytes", message: `at most ${most / 2 ** 20} MB` }] });
        const draftId = uuidOf(`${me}\n${key}`);
        const announced = JSON.stringify(body);
        const before = this.drafts.get(draftId);
        if (before?.status === "discarded") throw new Refused("not-found");
        if (before) {
          if (before.announced !== announced) throw new Refused("invalid-request", { errors: [{ field: "Idempotency-Key", message: "was used for another post" }] });
          return [200, { ...this.draftFor(before), facts: [fact("same-request", "Same request again: this draft already existed")] }];
        }
        if ([...this.drafts.values()].filter((d) => d.owner === me && d.status === "uploading").length >= 10) throw new Refused("too-many-drafts");
        this.needsStorage();
        const d = this.draft(me, { id: draftId, kind: body.kind, caption: body.caption, sizeBytes: body.sizeBytes, fingerprint: body.fingerprint, announced, refusal: this.nextRefusal });
        return [201, this.draftFor(d)];
      }
    }
    // What is left names one draft.
    const d = this.drafts.get(id);
    if (!d || d.owner !== me) throw new Refused("not-found");
    if (d.status === "discarded") {
      if (method === "DELETE") return [204, undefined];
      throw new Refused("not-found");
    }
    d.requests++;
    const open = () => {
      if (d.status !== "uploading") throw new Refused("draft-finished");
    };
    switch (`${method} ${template}`) {
      case "GET /api/drafts/{draftId}":
        return [200, this.draftFor(d)];
      case "DELETE /api/drafts/{draftId}":
        if (d.status !== "uploading" && d.status !== "refused") throw new Refused("draft-finished");
        this.move(d, "discarded");
        return [204, undefined];
      case "GET /api/drafts/{draftId}/upload":
        open();
        this.needsStorage();
        return [200, this.uploadOf(d)];
      case "POST /api/drafts/{draftId}/addresses":
        open();
        if (body.fingerprint !== d.fingerprint) throw new Refused("different-file");
        return [200, { items: body.parts.map((part: number) => ({ part, url: `${this.origins.door}/halfstop/uploads/${d.id}?partNumber=${part}&uploadId=u1&X-Amz-Expires=3600&X-Amz-Signature=secret-${++this.signed}` })), expiresAt: iso(Date.now() + 3600_000) }];
      case "PUT /api/drafts/{draftId}/parts/{part}": {
        open();
        const n = Number(url.pathname.split("/")[5]);
        const part = d.parts.get(n);
        if (!part || part.etag !== body.etag.replaceAll('"', "")) throw new Refused("part-not-stored");
        part.reported = true;
        d.version++;
        return [200, { part: n, stored: [...d.parts.values()].filter((p) => p.reported).length, parts: this.uploadOf(d).parts }];
      }
      case "POST /api/drafts/{draftId}/finish": {
        if (d.status === "uploading") {
          this.needsStorage();
          const { missing } = this.uploadOf(d);
          if (missing.length) throw new Refused("parts-missing", { missing });
          this.move(d, "finishing");
        }
        return [202, this.draftFor(d)];
      }
      case "GET /api/drafts/{draftId}/steps": {
        if (d.status === "uploading" || d.status === "finishing" || d.status === "uploaded") throw new Refused("not-found");
        const trouble = this.down.storage ? { what: "storage" as const, nextTryAt: iso(Date.now() + 8000) } : null;
        return [200, { step: d.step, pieces: d.pieces, trouble, facts: [fact("announced", "Storage announced the file 5.1 s after it was complete"), ...(d.pieces ? [fact("pieces", `${d.pieces.done} of ${d.pieces.total} pieces, ${d.pieces.tries} tries`)] : []), ...(trouble ? [fact("waiting-for", "Storage isn't answering; next try at 14:03:22")] : [])] } satisfies Steps];
      }
    }
    throw new Refused("not-found");
  }

  private needsStorage() {
    if (this.down.storage || this.down.edge) throw new Refused("storage-unavailable");
  }

  private person(id: string, me: string): Person {
    const p = PEOPLE.find((p) => p.id === id);
    if (!p) throw new Refused("not-found");
    const followers = [...this.follows.values()].filter((f) => f.has(id)).length + (id === POPULAR ? 60 : 0);
    return { ...p, followers, following: this.follows.get(id)!.size, popular: id === POPULAR, followedByMe: this.follows.get(me)!.has(id) };
  }

  private postFor(p: MockPost): Post {
    const m = media(p.media);
    const at = `${this.origins.edge}/media/${p.folder}`;
    return {
      id: p.id, authorId: p.author, caption: p.caption, kind: m.video ? "video" : "photo", createdAt: iso(p.at), width: m.width, height: m.height, preview: m.preview,
      pictures: m.pictures.map(({ width, height }) => ({ width, height, webpUrl: `${at}/${width}.webp`, jpegUrl: `${at}/${width}.jpg` })), video: m.video && { playlistUrl: `${at}/master.m3u8`, ...m.video },
    };
  }

  private feed(me: string, limit: number, cursor: string | null, newest = false): FeedPage {
    if (this.down.post && !newest) throw new Refused("posts-unavailable");
    const follows = this.stored.get(me)!;
    const popularMissing = this.down.follow || this.down.post;
    const all = this.posts.filter((p) => follows.has(p.author) && !(p.author === POPULAR && popularMissing) && (!cursor || p.id < cursor));
    const items = all.slice(0, limit).map((p) => this.postFor(p));
    const partial = popularMissing;
    const ended = partial ? items.length === 0 : all.length <= limit;
    return {
      items, nextCursor: ended ? null : items.at(-1)!.id, partial, missing: partial ? (items.length ? "popular-accounts" : "older-posts") : null, source: ended && !partial ? "built" : "stored", revision: this.revisions.get(me) ?? 0,
      facts: [partial ? fact("feed-partial", "follow-service didn't answer: popular accounts may be missing") : ended ? fact("feed-built", `Built on the spot from ${follows.size} accounts: the stored feed ended here`) : fact("feed-stored", `Stored feed: ${items.length} entries read, ${follows.has(POPULAR) ? 1 : 0} popular accounts asked`), fact("cache", `Cache server 1 of 3: ${items.length} posts found, 0 from DynamoDB`)],
    };
  }

  private draftFor(d: MockDraft): Draft {
    const parts = Math.ceil(d.sizeBytes / PART);
    const sent = d.status !== "uploading";
    return {
      id: d.id, kind: d.kind, status: d.status as DraftStatus, caption: d.caption, sizeBytes: d.sizeBytes, createdAt: iso(d.createdAt), upload: sent ? null : { parts, stored: [...d.parts.values()].filter((p) => p.reported).length },
      refusal: d.status === "refused" ? { reason: d.refusal!, text: REFUSALS[d.refusal!] } : null, postId: d.postId, version: d.version,
      facts: [...(sent ? [fact("straight-to-storage", `${(d.sizeBytes / 2 ** 20).toFixed(1)} MB went straight to storage, in ${parts} part${parts === 1 ? "" : "s"}`)] : []), ...(d.status === "posted" ? [fact("one-transaction", "Draft closed and post written in one transaction")] : [])],
    };
  }
  private uploadOf(d: MockDraft) {
    const parts = Math.ceil(d.sizeBytes / PART);
    const all = Array.from({ length: parts }, (_, i) => i + 1);
    const whole = (n: number) => d.parts.get(n)?.bytes === Math.min(PART, d.sizeBytes - (n - 1) * PART);
    return { draftId: d.id, sizeBytes: d.sizeBytes, fingerprint: d.fingerprint, partBytes: PART, parts, stored: all.filter(whole), missing: all.filter((n) => !whole(n)) };
  }

  // ── The upload door ──

  private async door(req: IncomingMessage, res: ServerResponse, url: URL) {
    const open = { "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "ETag" };
    if (this.down.edge) return void res.destroy();
    if (req.method === "OPTIONS") return void res.writeHead(204, { ...open, "Access-Control-Allow-Methods": "PUT", "Access-Control-Allow-Headers": "content-type" }).end();
    const draft = url.pathname.split("/").at(-1)!;
    const part = Number(url.searchParams.get("partNumber"));
    const bytes = await read(req, () => this.standstill?.({ draft, part }));
    if (!bytes) return void this.parts.push({ draft, part, status: 0, bytes: 0 }); // storage keeps a part only when all of it has arrived
    const answer = (status: number, headers: Record<string, string> = {}) => {
      this.parts.push({ draft, part, status, bytes: bytes.length });
      res.writeHead(status, { ...open, ...headers }).end();
    };
    if (req.headers["x-acting-as"]) this.violations.push("the page told the door who it is");
    const instead = this.atTheDoor?.({ draft, part });
    if (instead === "lost") return void res.destroy();
    if (instead) return answer(instead);
    if (this.down.storage) return answer(502);
    if (req.method !== "PUT" || !url.searchParams.get("X-Amz-Signature")) return answer(403);
    if (bytes.length > 6 * 2 ** 20) return answer(413);
    const d = this.drafts.get(draft);
    // A discarded one is aborted in storage by the sweep, later (contracts/drafts.md): until then the door is open.
    if (!d || (d.status !== "uploading" && d.status !== "discarded")) return answer(404);
    const etag = createHash("md5").update(bytes).digest("hex");
    d.parts.set(part, { etag, bytes: bytes.length, reported: false });
    answer(200, { ETag: `"${etag}"` });
  }

  // ── The edge ──

  private async edge(_: IncomingMessage, res: ServerResponse, url: URL) {
    if (this.down.edge) return void res.destroy();
    const [, folder, file] = /^\/media\/([0-9a-f-]{36})\/([\w./-]+)$/.exec(url.pathname) ?? [];
    const post = this.posts.find((p) => p.folder === folder);
    const source = post && path.join(MEDIA, post.media, file);
    const cache = this.cached.has(url.pathname) ? "HIT" : "MISS";
    const status = !source || !existsSync(source) ? 404 : cache === "MISS" && this.down.storage ? 502 : 200;
    this.files.push({ folder, file, status, cache });
    const types: Record<string, string> = { ".webp": "image/webp", ".jpg": "image/jpeg", ".m3u8": "application/vnd.apple.mpegurl", ".m4s": "video/mp4", ".mp4": "video/mp4" };
    res.writeHead(status, {
      "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "X-Cache-Status", "Timing-Allow-Origin": "*", "X-Cache-Status": cache, "Server-Timing": `edge;desc="${cache}"`,
      ...(status === 200 ? { "Cache-Control": "public, max-age=31536000, immutable", "Content-Type": types[path.extname(file)] } : {}),
    });
    if (status !== 200) return void res.end();
    this.cached.add(url.pathname);
    res.end(readFileSync(source!));
  }
}

/** contracts/drafts.md, "The draft's id". */
function uuidOf(text: string): string {
  const b = createHash("sha256").update(text).digest().subarray(0, 16);
  b[6] = (b[6] & 0x0f) | 0x80;
  b[8] = (b[8] & 0x3f) | 0x80;
  return b.toString("hex").replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, "$1-$2-$3-$4-$5");
}

/** The whole body, or null: who asked gave up in the middle. */
async function read(req: IncomingMessage, standstill?: () => Promise<void> | undefined): Promise<Buffer | null> {
  const all: Buffer[] = [];
  let bytes = 0;
  try {
    for await (const chunk of req) {
      all.push(chunk as Buffer);
      bytes += (chunk as Buffer).length;
      if (bytes >= 2 ** 20) await standstill?.();
    }
  } catch {
    return null;
  }
  return req.complete ? Buffer.concat(all) : null;
}

/** Something on every screen. */
export function furnish(mock: Mock) {
  const ago = (minutes: number) => Date.now() - minutes * 60_000;
  const long = "We walked up before sunrise, because somebody at the hostel had said that the mist goes by eight. It was gone by half past seven. What was left of it lay in the third valley, and for about ten minutes every ridge had its own grey, like paper torn and laid one over the other. Then the sun came round and it was only hills again.";
  const rows: [string, string, string, number][] = [
    ["cleo", "", "dunes", 9000], ["ben", "Waxing, three days to go", "moon", 7000], ["dan", "Late shift", "street", 4300], ["the-gallery", "Four oranges, natural light", "oranges", 2900], ["cleo", "Walking home the long way", "walk", 1500],
    ["dan", long, "hills", 1300], ["ben", "Ferry coming in", "ferry", 190], ["the-gallery", "A very tall one: 600 × 2400", "tower", 100], ["ben", "First light on the harbour", "harbour", 12],
  ];
  for (let i = 0; i < 30; i++) mock.post(["ben", "cleo", "dan"][i % 3], `From the archive, no. ${30 - i}`, ["dunes", "moon", "hills", "street", "harbour", "oranges"][i % 6], ago(40_000 - i * 900));
  for (const [author, caption, scene, minutes] of rows) mock.post(author, caption, scene, ago(minutes));
  mock.follow("ana", "ben", "cleo", "dan", "the-gallery");
  mock.follow("ben", "ana", "the-gallery");
  mock.follow("cleo", "ben");
  const half = mock.draft("ben", { caption: "The whole crossing, in one go", createdAt: ago(22) });
  for (const n of [1, 2, 3, 4]) half.parts.set(n, { etag: "x", bytes: PART, reported: true });
  mock.draft("ben", { caption: "Every minute of the market", status: "refused", refusal: "too-long", createdAt: ago(75), sizeBytes: 61_000_000 });
  return { half };
}
