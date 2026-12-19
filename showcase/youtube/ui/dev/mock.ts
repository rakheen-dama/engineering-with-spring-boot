// Benchreel without Benchreel: the gateway's API, the upload door and the edge, each on an address of its own as in the real
// app, in memory. For building the page and its browser tests; nothing in src/ imports this, so it is never in the bundle.
// Follows ../contracts; contract.ts checks every request and answer against the API's description.
import { createHash, randomUUID } from "node:crypto";
import { createReadStream, existsSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import path from "node:path";
import type { Bench, Clip, ClipCard, Fact, Person, Processing, Status, StepName, Steps } from "../src/app/types.ts";
import { operation } from "./contract.ts";
import { CLIPS, media } from "./media.ts";

const DIST = path.resolve(import.meta.dirname, "../dist");
const PART = 5 * 1024 * 1024;
const STEPS: StepName[] = ["uploaded", "checked", "cut", "transcoded", "published"];
const TEXTS: Record<string, string> = {
  "not-a-video": "This isn't a video we can read.", "no-picture": "There is only sound in this file, no picture.", "too-long": "This is longer than 10 minutes.",
  "picture-too-large": "The picture is larger than 1920 × 1080.", damaged: "The file begins well, but part of it can't be read.",
};
const KILN: Bench = { id: "kiln-lane", name: "Kiln Lane Pottery" };
const SPOKE: Bench = { id: "spoke-and-chain", name: "Spoke & Chain" };
export const PEOPLE: Person[] = [
  { id: "mara", name: "Mara", role: "maker", bench: KILN }, { id: "tomas", name: "Tomas", role: "maker", bench: SPOKE },
  { id: "ines", name: "Ines", role: "learner", bench: null }, { id: "wil", name: "Wil", role: "learner", bench: null },
];
const iso = (ms: number) => new Date(ms).toISOString();
const fact = (key: string, text: string): Fact => ({ key, text });

class Refused extends Error {
  readonly status: number;
  readonly code: string;
  readonly more: object;
  constructor(status: number, code: string, detail: string, more: object = {}) {
    super(detail);
    this.status = status;
    this.code = code;
    this.more = more;
  }
}

export interface MockClip {
  id: string;
  owner: Person;
  title: string;
  summary: string;
  status: Status;
  sizeBytes: number;
  fingerprint: string;
  createdAt: number;
  uploadedAt: number | null;
  readyAt: number | null;
  version: number;
  parts: Map<number, { etag: string; bytes: number; reported: boolean }>;
  requests: number;
  media: string;
  refusal: string | null;
  run: Processing | null;
  elapsed: number;
}

/** What is away, and what is slow. Change it while it runs. */
export interface Trouble {
  video: boolean;
  processing: boolean;
  storage: boolean;
  redis: boolean;
  postgres: boolean;
}

export interface ApiCall { method: string; path: string; status: number; person: string | null; body: any; key: string | null }

export class Mock {
  clips = new Map<string, MockClip>();
  positions = new Map<string, { viewing: number; order: number; position: number; at: number; clip: string; person: string }>();
  viewings = 10;
  down: Trouble = { video: false, processing: false, storage: false, redis: false, postgres: false };
  people = true;
  /** Next clips become this; a refusal's reason instead of a clip. */
  nextMedia = "bars";
  nextRefusal: string | null = null;
  /** One piece takes this long; three at a time. */
  pieceMs = 250;
  limits = { fileBytes: 500 * 2 ** 20, clipSeconds: 600, unfinished: 3 as const, width: 1920 as const, height: 1080 as const };
  /**
   * Answers instead of the mock, never answers ("late": nothing was done), or loses the answer ("lost": it was done). A lost
   * answer breaks off after its first bytes. "cut" breaks off before them: then Chrome sends the request again by itself, POST or not.
   */
  instead: ((call: { method: string; path: string; person: string | null; body: any }) => { status: number; code: string; more?: object } | "lost" | "cut" | "late" | undefined) | null = null;
  /** A call waits here before anything is done with it. */
  before: ((call: { method: string; path: string }) => Promise<void> | undefined) | null = null;
  /** Asked once the first MiB of a part is there: the door takes nothing more of it until this is settled. */
  standstill: ((part: { clip: string; part: number }) => Promise<void> | undefined) | null = null;
  atTheDoor: ((part: { clip: string; part: number; query: URLSearchParams }) => number | "lost" | "late" | undefined) | null = null;
  atTheEdge: ((file: { clip: string; file: string }) => number | "late" | undefined) | null = null;
  /** Watching addresses made before this one are answered 410 (or 403). */
  tokensSince = 0;
  refuseOldWith = 410;
  /** Part addresses made before this one are answered 403. */
  signaturesSince = 0;
  /** Signs differently every time, as the real one does each second. */
  private signed = 0;

  calls: ApiCall[] = [];
  /** What was sent to the door; status 0: it broke off. */
  parts: { clip: string; part: number; status: number; bytes: number }[] = [];
  watched: { clip: string; file: string; status: number; cache: string }[] = [];
  /** Whatever didn't keep to the contract. The tests want this empty. */
  violations: string[] = [];
  /** Idempotency-Key, with its maker: what it opened, and with which words. */
  private readonly opened = new Map<string, { id: string; announced: string }>();
  private cached = new Set<string>();
  private readonly servers: Server[] = [];
  private readonly clock: ReturnType<typeof setInterval>;
  origins = { app: "", door: "", edge: "" };

  constructor() {
    this.clock = setInterval(() => this.process(50), 50);
  }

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

  clip(owner: string, title: string, about: Partial<MockClip> = {}): MockClip {
    const person = PEOPLE.find((p) => p.id === owner)!;
    const now = Date.now();
    const status = about.status ?? "ready";
    const c: MockClip = {
      id: randomUUID(), owner: person, title, summary: "", status, sizeBytes: 12_000_000, fingerprint: "0".repeat(64), createdAt: now, uploadedAt: status === "unfinished" ? null : now,
      readyAt: status === "ready" ? now : null, version: 5, parts: new Map(), requests: 5, media: "bars", refusal: null, run: null, elapsed: 0, ...about,
    };
    this.clips.set(c.id, c);
    if (c.status === "ready") {
      c.run = this.runFor(c, true);
    }
    return c;
  }

  position(person: string, clip: MockClip, position: number, viewing = ++this.viewings, order = 1) {
    this.positions.set(`${person} ${clip.id}`, { viewing, order, position, at: Date.now(), clip: clip.id, person });
  }

  // ── Processing ──

  private runFor(c: MockClip, finished: boolean): Processing {
    const m = media(c.media);
    const at = iso(c.readyAt ?? c.uploadedAt ?? Date.now());
    return {
      workflowId: `process-${c.id}`, state: finished ? "finished" : "running",
      steps: STEPS.map((step) => ({ step, state: finished || step === "uploaded" ? "done" : "waiting", startedAt: step === "uploaded" || !finished ? null : at, endedAt: finished || step === "uploaded" ? at : null })),
      pieces: finished ? { total: m.pieces * m.qualities.length, done: m.pieces * m.qualities.length, tries: m.pieces * m.qualities.length } : null,
      qualities: finished ? m.qualities.map((q) => ({ name: q.name, pieces: Array.from({ length: m.pieces }, () => ({ state: "done" as const, tries: 1 })) })) : [],
    };
  }

  private process(ms: number) {
    for (const c of this.clips.values()) {
      if (c.status === "finishing" && !this.down.storage) this.change(c, { status: "uploaded", uploadedAt: Date.now() });
      if (this.down.processing) {
        // Killed: what was running is lost, and will be tried again.
        c.run?.qualities.forEach((q) => q.pieces.forEach((p) => p.state === "running" && (p.state = "waiting")));
        continue;
      }
      if (c.status !== "uploaded" && c.status !== "processing") continue;
      if (this.down.storage || this.down.video) continue;
      c.elapsed += ms;
      if (c.status === "uploaded" && c.elapsed >= 200) {
        this.change(c, { status: "processing" });
        c.run = this.runFor(c, false);
        this.step(c, "checked", "running");
        c.elapsed = 0;
      }
      if (c.status !== "processing" || !c.run) continue;
      const running = c.run.steps.find((s) => s.state === "running")?.step;
      if (running === "checked" && c.elapsed >= 150) {
        c.elapsed = 0;
        if (c.refusal) {
          this.step(c, "checked", "failed");
          c.run.state = "finished";
          this.change(c, { status: "refused" });
          continue;
        }
        this.step(c, "checked", "done");
        this.step(c, "cut", "running");
      } else if (running === "cut" && c.elapsed >= 200) {
        c.elapsed = 0;
        const m = media(c.media);
        c.run.qualities = m.qualities.map((q) => ({ name: q.name, pieces: Array.from({ length: m.pieces }, () => ({ state: "waiting" as const, tries: 0 })) }));
        c.run.pieces = { total: m.pieces * m.qualities.length, done: 0, tries: 0 };
        this.step(c, "cut", "done");
        this.step(c, "transcoded", "running");
      } else if (running === "transcoded") {
        const count = Math.max(...c.run.qualities.map((q) => q.pieces.length));
        const pieces = Array.from({ length: count }, (_, i) => c.run!.qualities.map((q) => q.pieces[i])).flat();
        const fill = () => {
          for (const p of pieces.filter((p) => p.state === "waiting").slice(0, 3 - pieces.filter((p) => p.state === "running").length)) {
            p.state = "running";
            p.tries++;
          }
        };
        fill();
        if (c.elapsed >= this.pieceMs) {
          c.elapsed = 0;
          const one = pieces.find((p) => p.state === "running");
          if (one) one.state = "done";
          fill();
        }
        c.run.pieces = { total: pieces.length, done: pieces.filter((p) => p.state === "done").length, tries: pieces.reduce((sum, p) => sum + p.tries, 0) };
        if (c.run.pieces.done === pieces.length) {
          this.step(c, "transcoded", "done");
          this.step(c, "published", "running");
          c.elapsed = 0;
        }
      } else if (running === "published" && c.elapsed >= 150) {
        this.step(c, "published", "done");
        c.run.state = "finished";
        this.change(c, { status: "ready", readyAt: Date.now() });
      }
    }
  }

  private step(c: MockClip, name: StepName, state: "running" | "done" | "failed") {
    const step = c.run!.steps.find((s) => s.step === name)!;
    step.state = state;
    if (state === "running") step.startedAt = iso(Date.now());
    else step.endedAt = iso(Date.now());
  }

  private change(c: MockClip, change: Partial<MockClip>) {
    Object.assign(c, change);
    c.version++;
  }

  // ── The gateway: the page, its headers, and the API ──

  /** The gateway's own (gateway/src, PagePolicy), with this mock's addresses. */
  policy(page: string): string {
    const scripts = [...page.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(([, s]) => ` 'sha256-${createHash("sha256").update(s).digest("base64")}'`).join("");
    const { door, edge } = this.origins;
    return `default-src 'self'; script-src 'self'${scripts}; style-src 'self' 'unsafe-inline'; img-src 'self' data: ${edge}; media-src 'self' blob:; connect-src 'self' ${door} ${edge}; `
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
    const header = req.headers["x-acting-as"];
    const person = typeof header === "string" ? header : null;
    const trace = randomUUID().replaceAll("-", "");
    const op = operation(method, url.pathname);
    const given = req.headers["idempotency-key"];
    const key = typeof given === "string" ? given : null;
    const call: ApiCall = { method, path: url.pathname, status: 0, person, body, key };
    this.calls.push(call);
    const answer = (status: number, value: unknown) => {
      call.status = status;
      const wrong = op?.answerWrong(status, value);
      if (wrong) this.violations.push(`${method} ${url.pathname} answered ${status}: ${wrong}`);
      res.writeHead(status, { "X-Trace-Id": trace, "Cache-Control": "no-store", ...(value === undefined ? {} : { "Content-Type": status >= 400 ? "application/problem+json" : "application/json" }), ...(status === 503 ? { "Retry-After": "5" } : {}) });
      res.end(value === undefined ? undefined : JSON.stringify(value));
    };
    const problem = (status: number, code: string, detail: string, more: object = {}) => answer(status, { title: code, status, detail, code, ...more });
    try {
      await this.before?.({ method, path: url.pathname });
      if (!op) throw new Refused(404, "not-found", "There is no such thing.");
      const instead = this.instead?.({ method, path: url.pathname, person, body });
      if (instead === "late") return;
      if (instead && instead !== "lost" && instead !== "cut") throw new Refused(instead.status, instead.code, "as the test wants it", instead.more);
      const who = PEOPLE.find((p) => p.id === person);
      if (op.role !== "anyone" && (!person || !this.people)) throw new Refused(401, "not-signed-in", "Say who you are.");
      if (op.service === "video-service" && this.down.video) throw new Refused(502, "upstream-unavailable", "video-service can't be reached.", { service: "video-service" });
      if (op.service === "processing-service" && this.down.processing) throw new Refused(502, "upstream-unavailable", "processing-service can't be reached.", { service: "processing-service" });
      if (op.role !== "anyone" && !who) throw new Refused(401, "person-unknown", "Nobody has this id.");
      if (op.role === "maker" && who!.role !== "maker") throw new Refused(403, "makers-only", "Only makers can do this.");
      const wrong = op.requestWrong(body) ?? op.keyWrong(key);
      if (wrong) {
        this.violations.push(`${method} ${url.pathname} was asked: ${wrong}`);
        throw new Refused(400, "invalid-request", "The request is wrong.", { errors: [{ field: "body", message: wrong }] });
      }
      const [status, value] = this.answerTo(method, op.template, url, who!, body, key);
      if (instead === "cut") return void res.destroy();
      if (instead === "lost") {
        res.writeHead(status, { "Content-Type": "application/json", "Content-Length": "1000" });
        res.write("{", () => res.destroy());
        return;
      }
      answer(status, value);
    } catch (e) {
      if (!(e instanceof Refused)) throw e;
      problem(e.status, e.code, e.message, e.more);
    }
  }

  private answerTo(method: string, template: string, url: URL, who: Person, body: any, key: string | null): [number, unknown] {
    const id = url.pathname.split("/")[3];
    switch (`${method} ${template}`) {
      case "GET /api/meta":
        return [200, { app: "youtube", name: "Benchreel", environment: "mock", jaegerUrl: "http://localhost:31130", temporalUrl: "http://localhost:31127/namespaces/default/workflows", lessonUrl: "https://github.com/", apiDocs: "/swagger-ui/index.html", people: this.people }];
      case "GET /api/system/health":
        return [200, { status: "UP", services: { gateway: "UP" } }];
      case "GET /api/people":
        if (!this.people) throw new Refused(401, "not-signed-in", "The switcher is off.");
        this.needsPostgres();
        return [200, { items: PEOPLE }];
      case "GET /api/shelf": {
        this.needsPostgres();
        const benches = [KILN, SPOKE].map((bench) => ({ bench, ...this.page(this.ready().filter((c) => c.owner.bench === bench), 12, null, (c) => this.card(c)) })).filter((b) => b.items.length);
        return [200, { benches: benches.map(({ bench, items, nextCursor }) => ({ bench, clips: items, nextCursor })).sort((a, b) => b.clips[0].readyAt.localeCompare(a.clips[0].readyAt)) }];
      }
      case "GET /api/benches/{bench}/clips":
        this.needsPostgres();
        return [200, this.page(this.ready().filter((c) => c.owner.bench!.id === id), Number(url.searchParams.get("limit") ?? 12), url.searchParams.get("cursor"), (c) => this.card(c))];
      case "GET /api/positions": {
        this.needsPostgres();
        const items = [...this.positions.values()].filter((p) => p.person === who.id && this.worth(p.clip, p.position) > 0).sort((a, b) => b.at - a.at).slice(0, 12)
          .map((p) => ({ clip: this.card(this.clips.get(p.clip)!), position: p.position, reportedAt: iso(p.at) }));
        return [200, { items, facts: [this.down.redis ? fact("position-from-postgres", "position from Postgres: Redis isn't answering") : fact("position-from-redis", "position from Redis")] }];
      }
      case "GET /api/clips/{id}": {
        const c = this.visible(id, who);
        if (this.down.postgres && this.down.redis) this.needsPostgres();
        return [200, this.clipFor(c, who, [this.down.redis ? fact("details-from-postgres", "clip details from Postgres: Redis isn't answering") : fact("details-from-cache", `clip details from cache, version ${c.version}`)])];
      }
      case "GET /api/clips/{id}/watch": {
        const c = this.readyClip(id);
        const m = media(c.media);
        return [200, { playlistUrl: this.signedFile(c, "master.m3u8"), expiresAt: iso(Date.now() + 6 * 3600_000), lengthSeconds: m.seconds, sound: m.sound, qualities: m.qualities }];
      }
      case "POST /api/clips/{id}/viewings": {
        this.needsPostgres();
        const c = this.readyClip(id);
        const stored = this.positions.get(`${who.id} ${c.id}`);
        return [201, { viewing: ++this.viewings, startAt: stored ? this.worth(c.id, stored.position) : 0, facts: [fact("position-from-redis", "position from Redis")] }];
      }
      case "PUT /api/clips/{id}/position": {
        const c = this.readyClip(id);
        if (this.down.redis) throw new Refused(503, "positions-unavailable", "Positions can't be saved right now.");
        const key = `${who.id} ${c.id}`;
        const stored = this.positions.get(key);
        const position = Math.min(body.position, media(c.media).seconds);
        if (stored && body.viewing < stored.viewing) return [200, { result: "superseded", position: stored.position, facts: [fact("position-superseded", `report ignored: viewing ${stored.viewing} is newer than ${body.viewing}`)] }];
        if (stored && body.viewing === stored.viewing && body.order <= stored.order) return [200, { result: "late", position: stored.position, facts: [fact("position-late", `report ignored: report ${stored.order} of this viewing was here first`)] }];
        this.position(who.id, c, position, body.viewing, body.order);
        return [200, { result: "saved", position, facts: [fact("position-saved", "position saved in Redis; in Postgres within 5 s")] }];
      }
      case "GET /api/bench/clips":
        this.needsPostgres();
        return [200, this.page(this.newest([...this.clips.values()].filter((c) => c.owner === who)), Number(url.searchParams.get("limit") ?? 12), url.searchParams.get("cursor"), (c) => this.clipFor(c, who, []))];
      case "GET /api/clips/{id}/steps": {
        const c = this.clips.get(id);
        if (!c || c.owner !== who || !c.run) throw new Refused(404, "not-found", "There is no run.");
        const p = c.run.pieces;
        const twice = p ? p.tries - p.total : 0;
        return [200, {
          ...c.run, trouble: this.down.storage ? { what: "storage", since: iso(Date.now() - 4000), nextTryAt: iso(Date.now() + 8000) } : null,
          facts: [fact("announced", "storage announced the file 4.9 s after it was complete"), ...(p ? [fact("pieces", twice > 0 ? `${p.total} pieces, ${p.tries} tries: ${twice} were running when a worker died` : `${p.done} of ${p.total} pieces, ${p.tries} tries`)] : []), ...(this.down.storage ? [fact("waiting-for", "storage isn't answering; the next try is at 14:03:22")] : [])],
        } satisfies Steps];
      }
      case "GET /api/uploads":
        this.needsPostgres();
        return [200, { limits: this.limits, items: this.newest([...this.clips.values()].filter((c) => c.owner === who && c.status === "unfinished")).map((c) => this.clipFor(c, who, [])) }];
      case "POST /api/uploads": {
        this.needsPostgres();
        const errors = [...(body.sizeBytes > this.limits.fileBytes ? [{ field: "sizeBytes", message: "at most 500 MB" }] : []), ...(body.title.trim() ? [] : [{ field: "title", message: "must not be blank" }])];
        if (errors.length) throw new Refused(400, "invalid-request", "The request is wrong.", { errors });
        const announced = JSON.stringify([body.title, body.summary, body.sizeBytes, body.fingerprint]);
        const before = key && this.opened.get(`${who.id} ${key}`);
        if (before) {
          if (before.announced !== announced) throw new Refused(400, "invalid-request", "The request is wrong.", { errors: [{ field: "Idempotency-Key", message: "was used for another upload" }] });
          const c = this.clips.get(before.id);
          if (!c) throw new Refused(404, "not-found", "It was discarded.");
          if (c.status !== "unfinished") throw new Refused(409, "upload-finished", "It is finished.");
          return [201, this.uploadOf(c)];
        }
        if ([...this.clips.values()].filter((c) => c.owner === who && c.status === "unfinished").length >= 3) throw new Refused(409, "too-many-unfinished", "Three uploads are unfinished.");
        this.needsStorage();
        const c = this.clip(who.id, body.title, { summary: body.summary, sizeBytes: body.sizeBytes, fingerprint: body.fingerprint, status: "unfinished", requests: 1, version: 1, media: this.nextMedia, refusal: this.nextRefusal });
        if (key) this.opened.set(`${who.id} ${key}`, { id: c.id, announced });
        return [201, this.uploadOf(c)];
      }
    }
    // What is left names one upload.
    const c = this.clips.get(id);
    if (!c || c.owner !== who) throw new Refused(404, "not-found", "There is no such upload.");
    c.requests++;
    const open = () => {
      if (c.status !== "unfinished") throw new Refused(409, "upload-finished", "It is finished.");
    };
    switch (`${method} ${template}`) {
      case "GET /api/uploads/{id}":
        open();
        this.needsStorage();
        return [200, this.uploadOf(c)];
      case "DELETE /api/uploads/{id}":
        open();
        this.clips.delete(id);
        return [204, undefined];
      case "POST /api/uploads/{id}/addresses": {
        open();
        if (body.fingerprint !== c.fingerprint) throw new Refused(409, "different-file", "That isn't the same file.");
        return [200, { items: body.parts.map((part: number) => ({ part, url: `${this.origins.door}/clips/uploads/${c.id}?partNumber=${part}&uploadId=u1&X-Amz-Date=${++this.signed}&X-Amz-Expires=3600&X-Amz-Signature=secret-${this.signed}` })), expiresAt: iso(Date.now() + 3600_000) }];
      }
      case "PUT /api/uploads/{id}/parts/{part}": {
        open();
        const n = Number(url.pathname.split("/")[5]);
        const part = c.parts.get(n);
        if (!part || part.etag !== body.etag.replaceAll('"', "")) throw new Refused(409, "part-not-stored", "Storage hasn't got it.");
        part.reported = true;
        return [200, { part: n, stored: [...c.parts.values()].filter((p) => p.reported).length, parts: Math.ceil(c.sizeBytes / PART) }];
      }
      case "POST /api/uploads/{id}/finish": {
        this.needsStorage();
        if (c.status === "unfinished") {
          const missing = this.uploadOf(c).missing;
          if (missing.length) throw new Refused(409, "parts-missing", "Some parts are missing.", { missing });
          this.change(c, { status: "uploaded", uploadedAt: Date.now() });
          c.elapsed = 0;
        }
        return [202, { clipId: c.id, status: c.status, facts: [fact("straight-to-storage", `${(c.sizeBytes / 1e6).toFixed(1)} MB went straight to storage; our services handled ${c.requests} small requests`)] }];
      }
    }
    throw new Refused(405, "method-not-allowed", "Not this way.");
  }

  private needsPostgres() {
    if (this.down.postgres) throw new Refused(503, "database-unavailable", "The database isn't answering.");
  }
  private needsStorage() {
    if (this.down.storage) throw new Refused(503, "storage-unavailable", "Storage isn't answering.");
  }
  private newest = (all: MockClip[]) => all.sort((a, b) => b.createdAt - a.createdAt || b.id.localeCompare(a.id));
  private ready = () => this.newest([...this.clips.values()].filter((c) => c.status === "ready")).sort((a, b) => b.readyAt! - a.readyAt!);
  private visible(id: string, who: Person): MockClip {
    const c = this.clips.get(id);
    if (!c || (c.status !== "ready" && c.owner !== who)) throw new Refused(404, "not-found", "There is no such clip.");
    return c;
  }
  private readyClip(id: string): MockClip {
    const c = this.clips.get(id);
    if (c?.status !== "ready") throw new Refused(404, "not-found", "There is no such clip.");
    return c;
  }
  private worth(clip: string, position: number) {
    return position >= 3 && position <= media(this.clips.get(clip)!.media).seconds - 5 ? position : 0;
  }
  private page<T>(all: MockClip[], limit: number, cursor: string | null, show: (c: MockClip) => T) {
    const from = cursor ? all.findIndex((c) => c.id === cursor) + 1 : 0;
    return { items: all.slice(from, from + limit).map(show), nextCursor: from + limit < all.length ? all[from + limit - 1].id : null };
  }
  private signedFile(c: MockClip, file: string) {
    return `${this.origins.edge}/v/secret${++this.signed}/${Math.floor(Date.now() / 1000) + 6 * 3600}/${c.id}/${file}`;
  }
  private card(c: MockClip): ClipCard {
    return { id: c.id, title: c.title, summary: c.summary, bench: c.owner.bench!, lengthSeconds: media(c.media).seconds, stillUrl: this.signedFile(c, "still.jpg"), readyAt: iso(c.readyAt!) };
  }
  private clipFor(c: MockClip, who: Person, facts: Fact[]): Clip {
    const [own, ready] = [c.owner === who, c.status === "ready"];
    return {
      id: c.id, title: c.title, summary: c.summary, bench: c.owner.bench!, status: c.status, sizeBytes: own ? c.sizeBytes : null, createdAt: iso(c.createdAt), uploadedAt: c.uploadedAt ? iso(c.uploadedAt) : null,
      readyAt: c.readyAt ? iso(c.readyAt) : null, lengthSeconds: ready ? media(c.media).seconds : null, stillUrl: ready ? this.signedFile(c, "still.jpg") : null,
      upload: c.status === "unfinished" ? { parts: Math.ceil(c.sizeBytes / PART), stored: [...c.parts.values()].filter((p) => p.reported).length } : null,
      refusal: c.status === "refused" ? { reason: c.refusal!, text: TEXTS[c.refusal!] } : null, processing: own && (ready || c.status === "refused") ? c.run : null, version: c.version,
      facts: own && c.status !== "unfinished" ? [...facts, fact("straight-to-storage", `${(c.sizeBytes / 1e6).toFixed(1)} MB went straight to storage; our services handled ${c.requests} small requests`)] : facts,
    };
  }
  private uploadOf(c: MockClip) {
    const parts = Math.ceil(c.sizeBytes / PART);
    const all = Array.from({ length: parts }, (_, i) => i + 1);
    return { clipId: c.id, title: c.title, summary: c.summary, sizeBytes: c.sizeBytes, fingerprint: c.fingerprint, partBytes: PART, parts, stored: all.filter((n) => c.parts.has(n)), missing: all.filter((n) => !c.parts.has(n)) };
  }

  // ── The upload door ──

  private async door(req: IncomingMessage, res: ServerResponse, url: URL) {
    const open = { "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "ETag" };
    if (req.method === "OPTIONS") return void res.writeHead(204, { ...open, "Access-Control-Allow-Methods": "PUT", "Access-Control-Allow-Headers": "*" }).end();
    const clip = url.pathname.split("/").at(-1)!;
    const part = Number(url.searchParams.get("partNumber"));
    const bytes = await read(req, () => this.standstill?.({ clip, part }));
    if (!bytes) return void this.parts.push({ clip, part, status: 0, bytes: 0 }); // storage keeps a part only when all of it has arrived
    const answer = (status: number, headers: Record<string, string> = {}) => {
      this.parts.push({ clip, part, status, bytes: bytes.length });
      res.writeHead(status, { ...open, ...headers }).end();
    };
    if (req.headers["x-acting-as"] || req.headers["content-type"]) this.violations.push("the page sent headers of its own to the door");
    if (this.down.storage) return answer(502);
    const instead = this.atTheDoor?.({ clip, part, query: url.searchParams });
    if (instead === "late") return; // never answers; the test ends it
    if (instead === "lost") return void res.destroy();
    if (instead) return answer(instead);
    if (req.method !== "PUT" || Number(url.searchParams.get("X-Amz-Date")) <= this.signaturesSince) return answer(403);
    if (bytes.length > 6 * 2 ** 20) return answer(413);
    const c = this.clips.get(clip);
    if (!c || c.status !== "unfinished") return answer(404);
    const etag = createHash("md5").update(bytes).digest("hex");
    c.parts.set(part, { etag, bytes: bytes.length, reported: false });
    answer(200, { ETag: `"${etag}"` });
  }

  expireSignatures() {
    this.signaturesSince = this.signed;
  }
  expireTokens(status = 410) {
    this.tokensSince = this.signed;
    this.refuseOldWith = status;
  }

  // ── The edge ──

  private async edge(_: IncomingMessage, res: ServerResponse, url: URL) {
    const open = { "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "X-Cache-Status" };
    const found = /^\/v\/secret(\d+)\/(\d+)\/([0-9a-f-]{36})\/([\w./-]+)$/.exec(url.pathname);
    const [, token, , clip, name] = found ?? [];
    const answer = (status: number, cache = "") => {
      this.watched.push({ clip, file: name, status, cache });
      return res.writeHead(status, { ...open, ...(cache ? { "X-Cache-Status": cache } : {}), ...(status === 200 ? { "Cache-Control": "public, max-age=31536000, immutable", "Content-Type": name.endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : name.endsWith(".jpg") ? "image/jpeg" : "video/mp4" } : {}) });
    };
    if (!found) return void res.writeHead(404, open).end();
    const instead = this.atTheEdge?.({ clip, file: name });
    if (instead === "late") return;
    if (instead) return void answer(instead).end();
    if (Number(token) <= this.tokensSince) return void answer(this.refuseOldWith).end();
    const c = this.clips.get(clip);
    const file = c && path.join(CLIPS, c.media, name);
    if (!file || !existsSync(file)) return void answer(404).end();
    const key = `${clip}/${name}`;
    const cache = this.cached.has(key) ? "HIT" : "MISS";
    if (cache === "MISS" && this.down.storage) return void answer(502).end();
    this.cached.add(key);
    answer(200, cache).end(readFileSync(file));
  }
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
  const add = (owner: string, title: string, summary: string, media: string, minutes: number) => mock.clip(owner, title, { summary, media, createdAt: ago(minutes + 1), uploadedAt: ago(minutes + 1), readyAt: ago(minutes) });
  add("mara", "Colour bars, 12 s", "Nothing, really: it is there to check the colours of your screen", "bars", 400);
  add("mara", "Centring a lump of clay", "Where to put your elbows, and why the wheel should run faster than you think", "upright", 300);
  const long = add("tomas", "Test pattern, 48 s", "How the picture gets coarser on a slow network, and recovers", "noise", 60);
  add("tomas", "Truing a wheel without a stand", "", "silent", 30);
  mock.position("ines", long, 18.4);
  mock.clip("mara", "Pulling a handle", { status: "refused", refusal: "too-long", createdAt: ago(90), run: null, sizeBytes: 411_000_000 });
  const half = mock.clip("mara", "Glazing the inside of a mug", { status: "unfinished", createdAt: ago(20), sizeBytes: 40_000_000 });
  for (const n of [1, 2, 3, 4]) half.parts.set(n, { etag: "x", bytes: PART, reported: n < 4 });
  return { long, half };
}
