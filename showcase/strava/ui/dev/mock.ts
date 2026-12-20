// Fellmark without Fellmark: the gateway's page and API, in memory. For building the page and its browser tests; nothing in
// src/ imports this, so it is never in the bundle. Follows ../contracts; contract.ts checks every request and answer.
import { createHash, randomUUID } from "node:crypto";
import { existsSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import path from "node:path";
import type { ActivityPage, Athlete, BoardEntry, Fact, Friend, Window } from "../src/app/types.ts";
import { activityIdAt, ACTIVITY_ID, startOf } from "../src/recorder/activityId.ts";
import { figures } from "../src/recorder/figures.ts";
import { course } from "../src/recorder/positions.ts";
import type { ActivityType, Points, StateChange } from "../src/recorder/types.ts";
import { operation } from "./contract.ts";
import { LiveStore } from "./liveStore.ts";

const DIST = path.resolve(import.meta.dirname, "../dist");
const DAY = 86_400_000;
const iso = (ms: number) => new Date(ms).toISOString();
const fact = (key: string, text: string): Fact => ({ key, text });
const person = (athleteId: string, name: string, country: string, type: ActivityType, companion = true) => ({ athleteId, name, country, type, companion });
export const PEOPLE = [
  person("ada", "Ada", "GB", "RIDE", false), person("ben", "Ben", "GB", "RUN", false), person("cleo", "Cleo", "KE", "RUN", false), person("dunja", "Dunja", "GB", "RUN"),
  person("emil", "Emil", "NO", "RIDE"), person("farah", "Farah", "ZA", "RUN"), person("goran", "Goran", "NO", "RIDE"), person("hana", "Hana", "ZA", "RUN"),
];
const TEXTS: Record<string, string> = {
  "invalid-request": "Something in the request is not right.", "not-signed-in": "Choose who you are first.", "person-unknown": "Nobody has this name here yet.", "not-yours": "Only the athlete themself may do this.",
  "not-found": "There is nothing here.", "not-live": "Not out right now.", "points-missing": "Some points of this activity never arrived.", "already-out": "Already out.",
  "upstream-unavailable": "A part of Fellmark can't be reached.", busy: "Too much at once. Try again shortly.", "database-unavailable": "The database isn't answering. Nothing was changed.",
  "storage-unavailable": "The full route can't be loaded right now.", "live-unavailable": "Following isn't available right now.", "leaderboards-unavailable": "The leaderboards aren't available right now.",
  "being-rebuilt": "This is being put together again. Try again in a moment.", unexpected: "Something went wrong on our side.",
};

class Refused extends Error {
  readonly status: number;
  readonly code: string;
  readonly more: object;
  constructor(status: number, code: string, more: object = {}) {
    super(TEXTS[code] ?? code);
    this.status = status;
    this.code = code;
    this.more = more;
  }
}

export interface Kept { athleteId: string; page: ActivityPage; route: Points; archived: boolean }
export interface ApiCall { method: string; path: string; query: string; status: number; as: string | null; body: any; answer: any; at: number; viaWorker: boolean }
type Asked = Pick<ApiCall, "method" | "path" | "as" | "body">;

export class Mock {
  people: Athlete[] = PEOPLE.map(({ athleteId, name, country }) => ({ athleteId, name, country }));
  /** "ada>ben": Ada's yes or no about Ben, and when it changed. */
  said = new Map<string, { yes: boolean; at: number }>();
  activities = new Map<string, Kept>();
  uploads = new Map<string, Map<number, Points>>();
  live = new LiveStore();
  outings = new Map<string, { activityId: string; startedAt: number; endsAt: number }>();
  demo = true;
  /** What is away. Change it while it runs. */
  down = { activity: false, live: false, leaderboard: false, companions: false, storage: false, rebuilding: false };
  /** Answers instead of the mock; or "lost": it was done, and the connection breaks before the answer. */
  instead: ((asked: Asked) => { status: number; code: string; more?: object } | { page: string } | "lost" | undefined) | null = null;
  /** A call waits here after it was done, before it is answered. */
  hold: ((asked: Asked) => Promise<void> | undefined) | null = null;
  /** Changes the files of the page: another version of it. null: there is no such file. */
  file: ((name: string, body: Buffer) => Buffer | { type: string; body: string } | null) | null = null;

  calls: ApiCall[] = [];
  /** Whatever didn't keep to the contract. The tests want this empty. */
  violations: string[] = [];
  origin = "";
  private server: Server | null = null;
  private clock = 1;

  constructor() {
    for (const [a, b] of [["ada", "ben"], ["ada", "dunja"], ["ada", "emil"], ["ben", "dunja"], ["ben", "goran"], ["cleo", "hana"]]) {
      this.say(a, b, true);
      this.say(b, a, true);
    }
    this.say("goran", "ada", true);
  }

  async start(port = 0) {
    this.server = createServer((req, res) => void this.answer(req, res).catch((e) => {
      this.violations.push(String(e?.stack ?? e));
      res.destroy();
    }));
    await new Promise<void>((resolve, reject) => this.server!.once("error", reject).listen(port, "127.0.0.1", resolve));
    this.origin = `http://localhost:${(this.server.address() as AddressInfo).port}`;
    return this;
  }

  async stop() {
    this.server?.closeAllConnections();
    await new Promise((r) => this.server?.close(r));
  }

  // ── For the tests ──

  say(athleteId: string, friendId: string, yes: boolean) {
    const key = `${athleteId}>${friendId}`;
    if ((this.said.get(key)?.yes ?? false) !== yes) this.said.set(key, { yes, at: this.clock++ });
  }
  friends = (a: string, b: string) => a === b || (!!this.said.get(`${a}>${b}`)?.yes && !!this.said.get(`${b}>${a}`)?.yes);
  of = (athleteId: string) => [...this.activities.values()].filter((k) => k.athleteId === athleteId && k.page.state === "COMPLETE");
  saves = () => this.calls.filter((c) => c.method === "PUT" && c.path.includes("/activities/"));
  updates = () => this.calls.filter((c) => c.method === "POST" && c.path.endsWith("/live"));

  /** An activity that was saved some time ago. */
  past(athleteId: string, type: ActivityType, ago: number, minutes: number, { archived = false, pause = 0 } = {}): Kept {
    const start = Date.now() - ago;
    const states: StateChange[] = [{ state: "STARTED", at: iso(start) }];
    const way = course({ 0: { lat: 54.6, lon: -3.13 }, 1: { lat: 60.39, lon: 5.32 } }[athleteId.length % 2]!);
    const points: Points = { lat: [], lon: [], at: [] };
    const step = type === "RIDE" ? 2 : 5;
    const seconds = minutes * 60;
    for (let s = 0; s <= seconds; s += step) {
      const paused = pause && s > seconds / 2 && s < seconds / 2 + pause;
      if (!paused) {
        points.lat.push(way.at().lat);
        points.lon.push(way.at().lon);
        points.at.push(start + s * 1000);
      }
      way.go(type === "RIDE" ? 16 : 15);
    }
    if (pause) states.push({ state: "PAUSED", at: iso(start + (seconds / 2) * 1000) }, { state: "STARTED", at: iso(start + (seconds / 2 + pause) * 1000) });
    states.push({ state: "COMPLETE", at: iso(start + seconds * 1000) });
    return this.keep(athleteId, activityIdAt(start), type, states, points, archived);
  }

  private keep(athleteId: string, activityId: string, type: ActivityType, states: StateChange[], route: Points, archived = false): Kept {
    const n = route.at.length;
    const picked = n <= 64 ? route.at.map((_, i) => i) : Array.from({ length: 64 }, (_, i) => Math.floor((i * (n - 1)) / 63));
    const end = states.at(-1)!.at;
    const page: ActivityPage = {
      activityId, athlete: this.athlete(athleteId), type, startedAt: states[0].at, endedAt: end, ...figures(states, route, Date.parse(end)), points: n, outline: { lat: picked.map((i) => route.lat[i]), lon: picked.map((i) => route.lon[i]) },
      state: "COMPLETE", states, version: 1, facts: [],
    };
    const kept = { athleteId, page, route, archived };
    this.activities.set(`${athleteId}/${activityId}`, kept);
    return kept;
  }

  private athlete = (id: string) => this.people.find((p) => p.athleteId === id) ?? { athleteId: id, name: id, country: "GB" };

  // ── The gateway ──

  /** As the gateway's page policy is meant to be (contracts/README.md, "The page's needs"). */
  policy(page: string): string {
    const scripts = [...page.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(([, s]) => ` 'sha256-${createHash("sha256").update(s).digest("base64")}'`).join("");
    return `default-src 'self'; script-src 'self'${scripts}; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`;
  }

  private async answer(req: IncomingMessage, res: ServerResponse) {
    const url = new URL(req.url!, "http://mock");
    if (url.pathname.startsWith("/api/")) return this.api(req, res, url);
    const types: Record<string, string> = { ".html": "text/html;charset=UTF-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml", ".webmanifest": "application/manifest+json" };
    const asked = path.join(DIST, path.normalize(decodeURIComponent(url.pathname)));
    const isFile = asked.startsWith(DIST) && existsSync(asked) && statSync(asked).isFile();
    if (!isFile && path.extname(url.pathname)) return void res.writeHead(404).end();
    const name = isFile ? path.relative(DIST, asked) : "index.html";
    let body: Buffer | string = readFileSync(path.join(DIST, name));
    let type = types[path.extname(name)] ?? "application/octet-stream";
    const other = this.file?.(name, body);
    if (other === null) return void res.writeHead(404).end();
    if (other && "type" in other) ({ type, body } = other as { type: string; body: string });
    else if (other) body = other as Buffer;
    res.writeHead(200, {
      "Content-Type": type, "Cache-Control": name.startsWith("assets/") ? "max-age=31536000, public, immutable" : "no-cache", "Content-Security-Policy": this.policy(readFileSync(path.join(DIST, "index.html"), "utf8")),
      "Permissions-Policy": "geolocation=(self)", "X-Content-Type-Options": "nosniff", "Referrer-Policy": "no-referrer",
    });
    res.end(body);
  }

  private async api(req: IncomingMessage, res: ServerResponse, url: URL) {
    const method = req.method!;
    const chunks: Buffer[] = [];
    try {
      for await (const c of req) chunks.push(c as Buffer);
    } catch {
      return; // broke off halfway: nobody has asked for anything
    }
    const raw = Buffer.concat(chunks);
    const body = raw.length ? JSON.parse(raw.toString()) : undefined;
    const as = typeof req.headers["x-acting-as"] === "string" ? req.headers["x-acting-as"] : null;
    const op = operation(method, url.pathname);
    const call: ApiCall = { method, path: url.pathname, query: url.search, status: 0, as, body, answer: undefined, at: Date.now(), viaWorker: req.headers["sec-fetch-dest"] === "serviceworker" };
    this.calls.push(call);
    const say = async (status: number, value: unknown) => {
      call.status = status;
      call.answer = value;
      const wrong = op?.answerWrong(status, value);
      if (wrong) this.violations.push(`${method} ${url.pathname} answered ${status}: ${wrong}`);
      await this.hold?.(call);
      res.writeHead(status, { "X-Trace-Id": randomUUID().replaceAll("-", ""), "Cache-Control": "no-store", ...(value === undefined ? {} : { "Content-Type": status >= 400 ? "application/problem+json" : "application/json" }), ...(status === 503 ? { "Retry-After": "1" } : {}) });
      res.end(value === undefined ? undefined : JSON.stringify(value));
    };
    try {
      const instead = this.instead?.(call);
      if (instead && instead !== "lost") {
        if ("page" in instead) return void res.writeHead(200, { "Content-Type": "text/html" }).end(instead.page);
        throw new Refused(instead.status, instead.code, instead.more);
      }
      if (!op) throw new Refused(404, "not-found");
      const away = { "activity-service": this.down.activity, "live-service": this.down.live, "leaderboard-service": this.down.leaderboard, companions: this.down.companions }[op.service];
      if (op.role !== "anyone" && (!as || !this.demo)) throw new Refused(401, "not-signed-in");
      if (away) throw new Refused(502, "upstream-unavailable", { service: op.service });
      const wrong = op.requestWrong(body, url.searchParams);
      if (wrong) {
        this.violations.push(`${method} ${url.pathname} was asked: ${wrong}`);
        throw new Refused(400, "invalid-request", { errors: [{ field: "body", message: wrong }] });
      }
      const [status, value] = this.done(method, op.template, url, as ?? "", body);
      if (instead === "lost") {
        call.status = status;
        res.writeHead(status, { "Content-Type": "application/json", "Content-Length": "1000" });
        return void res.write("{", () => res.destroy());
      }
      await say(status, value);
    } catch (e) {
      if (!(e instanceof Refused)) throw e;
      await say(e.status, { type: "about:blank", title: e.code, status: e.status, detail: e.message, code: e.code, ...e.more });
    }
  }

  private done(method: string, template: string, url: URL, me: string, body: any): [number, unknown] {
    const [, , , athleteId, , activityId, , first] = url.pathname.split("/");
    const known = (id: string) => this.people.some((p) => p.athleteId === id);
    const key = `${athleteId}/${activityId}`;
    const query = url.searchParams;
    if (template.startsWith("/api/athletes/{athleteId}") && method !== "GET" && athleteId !== me) throw new Refused(403, "not-yours");
    const inTime = (ms: number, field: string) => {
      if (ms > Date.now() + 600_000 || ms < Date.now() - 365 * DAY) throw new Refused(400, "invalid-request", { errors: [{ field, message: ms > Date.now() ? "is more than 10 minutes ahead" : "is more than 365 days back" }] });
    };
    const mayActivity = () => {
      const kept = this.activities.get(key);
      if (!kept || kept.page.state === "DELETED" || !this.friends(me, athleteId)) throw new Refused(404, "not-found");
      return kept;
    };
    const friend = (id: string): Friend | null => {
      const [mine, theirs] = [this.said.get(`${me}>${id}`), this.said.get(`${id}>${me}`)];
      const status = mine?.yes ? (theirs?.yes ? "friends" : "asked") : theirs?.yes && theirs.at > (mine?.at ?? 0) ? "asks-you" : null;
      return status && { athlete: this.athlete(id), status };
    };
    switch (`${method} ${template}`) {
      case "GET /api/meta":
        return [200, { app: "strava", name: "Fellmark", environment: "local", jaegerUrl: "http://localhost:31130", lessonUrl: "https://example.org/lesson", apiDocs: "/swagger-ui.html", demo: this.demo }];
      case "GET /api/people":
        if (!this.demo) throw new Refused(401, "not-signed-in");
        return [200, { items: this.people }];
      case "GET /api/athletes":
        return [200, { items: query.get("ids")!.split(",").filter(known).map(this.athlete) }];
      case "GET /api/friends": {
        const order = ["friends", "asks-you", "asked"];
        return [200, { items: this.people.map((p) => friend(p.athleteId)).filter((f) => f !== null).sort((a, b) => order.indexOf(a.status) - order.indexOf(b.status)) }];
      }
      case "PUT /api/friends/{friendId}":
        if (!known(athleteId)) throw new Refused(404, "not-found");
        if (athleteId === me) throw new Refused(400, "invalid-request", { errors: [{ field: "friendId", message: "must be somebody else" }] });
        this.say(me, athleteId, true);
        return [200, friend(athleteId)];
      case "DELETE /api/friends/{friendId}":
        this.say(me, athleteId, false);
        return [204, undefined];
      case "GET /api/feed": {
        const of = query.get("of") ?? "friends";
        const limit = Number(query.get("limit") ?? 20);
        const all = [...this.activities.values()].filter((k) => k.page.state === "COMPLETE" && (of === "me" ? k.athleteId === me : k.athleteId !== me && this.friends(me, k.athleteId)))
          .sort((a, b) => Date.parse(b.page.endedAt) - Date.parse(a.page.endedAt) || (a.page.activityId < b.page.activityId ? 1 : -1));
        const from = query.has("cursor") ? all.findIndex((k) => `${k.athleteId}/${k.page.activityId}` === query.get("cursor")) + 1 : 0;
        const items = all.slice(from, from + limit);
        const last = items.at(-1);
        return [200, {
          items: items.map(({ page: { state: _s, states: _t, version: _v, facts: _f, ...activity } }) => activity), nextCursor: last && from + limit < all.length ? `${last.athleteId}/${last.page.activityId}` : null, facts: [fact("shards-asked", "3 friends on 2 of 4 shards")],
        }];
      }
      case "PUT /api/athletes/{athleteId}/activities/{activityId}/points/{first}": {
        if (!ACTIVITY_ID.test(activityId)) throw new Refused(400, "invalid-request");
        inTime(startOf(activityId), "activityId");
        const points = body as Points;
        points.at.forEach((at, i) => inTime(at, `points.at[${i}]`));
        if (points.at.some((at, i) => i > 0 && at <= points.at[i - 1])) throw new Refused(400, "invalid-request", { errors: [{ field: "points.at", message: "must be later than the one before" }] });
        if (this.activities.has(key)) return [204, undefined];
        const upload = this.uploads.get(key) ?? new Map<number, Points>();
        this.uploads.set(key, upload);
        if (!upload.has(Number(first))) upload.set(Number(first), points);
        return [204, undefined];
      }
      case "PUT /api/athletes/{athleteId}/activities/{activityId}": {
        const before = this.activities.get(key);
        if (before) return [200, { ...before.page, facts: [fact("saved-before", "saved before: this request changed nothing")] }];
        inTime(startOf(activityId), "activityId");
        (body.states as StateChange[]).forEach((s, i) => inTime(Date.parse(s.at), `states[${i}].at`));
        const route: Points = { lat: [], lon: [], at: [] };
        for (const [from, chunk] of [...(this.uploads.get(key) ?? [])].sort(([a], [b]) => a - b)) {
          const skip = route.at.length - from;
          if (skip < 0) break;
          for (const column of ["lat", "lon", "at"] as const) route[column].push(...chunk[column].slice(skip));
        }
        if (route.at.length < body.points) throw new Refused(409, "points-missing", { missingFrom: route.at.length });
        for (const column of ["lat", "lon", "at"] as const) route[column].length = body.points;
        const { page } = this.keep(athleteId, activityId, body.type, body.states, route);
        this.uploads.delete(key);
        return [200, { ...page, facts: [fact("shard", "shard 3 of 4"), fact("saved", `${body.points} points as 640 bytes, saved with one event in one transaction`)] }];
      }
      case "GET /api/athletes/{athleteId}/activities/{activityId}":
        return [200, { ...mayActivity().page, facts: [fact("shard", "shard 3 of 4")] }];
      case "PATCH /api/athletes/{athleteId}/activities/{activityId}": {
        const { page } = mayActivity();
        if (page.type !== body.type) Object.assign(page, { type: body.type, version: page.version + 1 });
        return [200, page];
      }
      case "DELETE /api/athletes/{athleteId}/activities/{activityId}": {
        const kept = this.activities.get(key);
        if (!kept) throw new Refused(404, "not-found");
        kept.page.state = "DELETED";
        return [204, undefined];
      }
      case "GET /api/athletes/{athleteId}/activities/{activityId}/route": {
        const { route, archived } = mayActivity();
        if (archived && this.down.storage) throw new Refused(503, "storage-unavailable");
        return [200, { points: route, facts: [archived ? fact("route-from-archive", "route: 1.4 KB from the archive") : fact("route-from-postgres", "route: 1.4 KB in Postgres")] }];
      }
      case "GET /api/live":
        return [200, {
          serverTime: iso(Date.now()), items: [...this.live.sessions].filter(([id]) => id !== me && this.friends(me, id)).map(([id, s]) => ({ athleteId: id, activityId: s.activityId, type: s.type, state: s.state, distanceMeters: s.distanceMeters, movingSeconds: s.movingSeconds, heardAt: iso(s.heardAt) })),
        }];
      case "POST /api/athletes/{athleteId}/live":
        if (startOf(body.activityId) > Date.now() + 600_000) throw new Refused(400, "invalid-request");
        if (body.points.seq.length > 100) this.violations.push("more than 100 points in a live update");
        this.live.update(athleteId, body);
        return [204, undefined];
      case "GET /api/athletes/{athleteId}/live": {
        const view = this.friends(me, athleteId) && this.live.view(athleteId, query.get("activity"), Number(query.get("since") ?? 0));
        if (!view) throw new Refused(404, "not-live");
        return [200, view];
      }
      case "GET /api/leaderboards/{type}": {
        if (this.down.rebuilding) throw new Refused(503, "being-rebuilt");
        const type = athleteId as ActivityType;
        const [region, window, limit] = [query.get("region") ?? "world", (query.get("window") ?? "all-time") as Window, Number(query.get("limit") ?? 10)];
        const days = { day: 1, week: 7, month: 30, "all-time": Infinity }[window];
        const today = Math.floor(Date.now() / DAY);
        const sums = new Map<string, number>();
        for (const { athleteId: id, page } of this.activities.values())
          if (page.state === "COMPLETE" && page.type === type && (region === "world" || page.athlete.country === region) && today - Math.floor(Date.parse(page.endedAt) / DAY) < days) sums.set(id, (sums.get(id) ?? 0) + page.distanceMeters);
        const all: BoardEntry[] = [...sums].filter(([, m]) => m > 0).sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? 1 : -1)).map(([id, metres], i) => ({ rank: i + 1, athleteId: id, metres }));
        return [200, { type, region, window, entries: all.slice(0, limit), me: all.find((e) => e.athleteId === me) ?? null, facts: [fact("board-merged", "board merged from 7 days, 3 s ago")] }];
      }
      case "GET /api/companions":
        return [200, { seeded: true, items: PEOPLE.filter((p) => p.companion).map((p) => this.companion(p.athleteId)) }];
      case "POST /api/companions/{athleteId}/outing": {
        if (!PEOPLE.some((p) => p.companion && p.athleteId === athleteId)) throw new Refused(404, "not-found");
        if (this.outings.has(athleteId)) throw new Refused(409, "already-out");
        const now = Date.now();
        this.outings.set(athleteId, { activityId: activityIdAt(now), startedAt: now, endsAt: now + body.minutes * 60_000 });
        return [201, this.companion(athleteId)];
      }
      case "DELETE /api/companions/{athleteId}/outing":
        this.outings.delete(athleteId);
        return [204, undefined];
      default:
        throw new Refused(404, "not-found");
    }
  }

  private companion(id: string) {
    const outing = this.outings.get(id);
    return { athlete: this.athlete(id), type: PEOPLE.find((p) => p.athleteId === id)!.type, outing: outing ? { activityId: outing.activityId, startedAt: iso(outing.startedAt), endsAt: iso(outing.endsAt), distanceMeters: 480, points: 60 } : null, unsaved: 0 };
  }
}

/** A week of it, to look at. */
export function furnish(mock: Mock) {
  const H = 3_600_000;
  mock.past("ben", "RUN", 5 * H, 34);
  mock.past("emil", "RIDE", 9 * H, 58, { pause: 400 });
  const ada = mock.past("ada", "RIDE", 26 * H, 47, { pause: 300 });
  mock.past("dunja", "RUN", 29 * H, 22);
  mock.past("goran", "RIDE", 30 * H, 52);
  mock.past("hana", "RUN", 50 * H, 41);
  mock.past("cleo", "RUN", 51 * H, 56);
  mock.past("farah", "RUN", 52 * H, 25);
  mock.past("ben", "RUN", 53 * H, 48);
  mock.past("ada", "RUN", 76 * H, 25);
  return { ada, old: mock.past("ada", "RIDE", 150 * 24 * H, 40, { archived: true }) };
}

/** Somebody out, with a live update every 2 s as their phone would send it. Returns "stop". */
export function out(mock: Mock, athleteId: string, type: ActivityType = "RIDE", already = 40) {
  const start = Date.now() - already * 2000;
  const activityId = activityIdAt(start);
  const way = course({ lat: 54.6, lon: -3.13 });
  let n = 0;
  const step = (at: number) => {
    const place = way.at();
    way.go(type === "RIDE" ? 16 : 6);
    mock.live.update(athleteId, { activityId, type, state: "RECORDING", distanceMeters: n * (type === "RIDE" ? 16 : 6), movingSeconds: n * 2, points: { seq: [n], lat: [place.lat], lon: [place.lon], at: [at] } });
    n++;
  };
  while (n <= already) step(start + n * 2000);
  const timer = setInterval(() => step(Date.now()), 2000);
  return () => clearInterval(timer);
}
