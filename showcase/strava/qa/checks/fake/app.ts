// A small Fellmark after contracts/, all in memory: so that the journeys can be tried without the app, and be shown to fail when one
// thing is broken. Not the app, and no model for it.
//   node checks/fake/app.ts <port> [what is broken, by commas]
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import { columns, figures, outlineOf, points as fromColumns, type Columns, type Point, type StateChange } from "../../support/geo.ts";
import { expected, WINDOWS, type Effort, type Window } from "../../support/boards.ts";
import { madeUp } from "../../support/api.ts";
import { SHARDS, shardOf } from "../../support/stack.ts";

const port = Number(process.argv[2]);
const breaks = new Set((process.argv[3] ?? "").split(",").filter(Boolean));
const broken = (what: string) => breaks.has(what);

const PEOPLE: Record<string, [string, string]> = { ada: ["Ada", "GB"], ben: ["Ben", "GB"], cleo: ["Cleo", "KE"], dunja: ["Dunja", "GB"], emil: ["Emil", "NO"], farah: ["Farah", "ZA"], goran: ["Goran", "NO"], hana: ["Hana", "ZA"] };
interface Saved { athlete: string; id: string; type: "RUN" | "RIDE"; states: StateChange[]; points: Point[]; version: number; state: "COMPLETE" | "DELETED"; archived: boolean; gone?: boolean }
const activities = new Map<string, Saved>();
const chunks = new Map<string, Map<number, Point[]>>();
const yes = new Map<string, boolean>();
for (const [a, b] of [["ada", "ben"], ["ada", "dunja"], ["ada", "emil"], ["ben", "dunja"], ["ben", "goran"], ["cleo", "hana"]]) yes.set(`${a}|${b}`, true).set(`${b}|${a}`, true);
const down = new Set<string>();
const SERVICES = ["gateway", "activity-service", "live-service", "leaderboard-service", "companions", "postgres", "kafka", "redis", "rustfs", "jaeger"];
const started = new Map(SERVICES.map((s) => [s, new Date().toISOString()]));
const restarts = new Map<string, number>();
let [storageWasDown, large, looks] = [false, 0, 0];

// ── What others hear through Kafka ──
let efforts = new Map<string, Effort>();
let added = new Map<string, number>(); // broken "counts-twice": what is added up per event
const outbox: string[] = [];
let livesFriends = new Map(yes);
const sessions = new Map<string, { activity: string; type: string; state: string; distance: number; moving: number; heard: number; points: { n: number; seq: number; lat: number; lon: number; at: number }[] }>();
let arrivals = Date.now() * 1000;
let redisSince = 0;
const whole = (after: number) => Date.now() - redisSince > after;

const figuresOf = (a: Saved) => {
  const f = figures(a.points, a.states);
  return broken("pause-counts") ? { ...f, distanceMeters: figures(a.points, [a.states[0], a.states.at(-1)!]).distanceMeters } : f;
};
setInterval(() => {
  if (!down.has("kafka")) {
    if (!down.has("redis") && whole(1200)) livesFriends = broken("withdrawn-forgotten") && redisSince ? new Map([...yes].map(([k]) => [k, true])) : new Map(yes);
    if (!down.has("redis") && !down.has("leaderboard-service") && !down.has("postgres") && !(broken("late-events") && redisSince && !whole(40_000)))
      for (const key of outbox.splice(0)) {
        const a = activities.get(key)!;
        const { distanceMeters } = figuresOf(a);
        if (a.state === "DELETED" || !distanceMeters) efforts.delete(key);
        else efforts.set(key, { athlete: a.athlete, activity: a.id, country: PEOPLE[a.athlete][1], type: a.type, day: a.states.at(-1)!.at.slice(0, 10), metres: distanceMeters });
        added.set(key, (added.get(key) ?? 0) + 1);
      }
  }
}, 200).unref();
setInterval(() => {
  if (!down.has("rustfs")) for (const a of activities.values()) if (Date.parse(a.states[0].at) < Date.now() - 100 * 86_400_000) {
    if (a.archived) continue;
    a.archived = true;
    if (broken("archive-drops-others")) for (const other of activities.values()) if (other !== a) other.gone = true;
    if (broken("archive-changes-a-point")) a.points = a.points.with(17, { ...a.points[17], lat: a.points[17].lat + 0.000001 });
  }
}, 3000).unref();

// A little history, so that the boards and the feeds have something in them.
for (const [i, athlete] of Object.keys(PEOPLE).entries())
  for (const days of [1, 4, 8]) {
    const r = madeUp({ count: 40 + 7 * i + days, end: Date.now() - days * 86_400_000, type: i % 2 ? "RUN" : "RIDE" });
    activities.set(`${athlete}/${r.id}`, { athlete, ...r, version: 1, state: "COMPLETE", archived: false });
    outbox.push(`${athlete}/${r.id}`);
  }

// ── The API ──
class Problem extends Error {
  status: number;
  more: object;
  code: string;
  constructor(status: number, code: string, detail = "", more = {}) {
    super(detail);
    [this.status, this.code, this.more] = [status, code, more];
  }
}
const invalid = (field: string, message: string) => broken("blank-refusal") ? new Problem(400, "invalid-request") : new Problem(400, "invalid-request", "Something in the request is not right.", { errors: [{ field, message }] });
const friends = (map: Map<string, boolean>, a: string, b: string) => Boolean(map.get(`${a}|${b}`) && map.get(`${b}|${a}`));
const maySee = (who: string, athlete: string) => who === athlete || friends(yes, who, athlete) || broken("stranger-reads");
const person = (id: string) => ({ athleteId: id, name: PEOPLE[id][0], country: PEOPLE[id][1] });
const page = (a: Saved) => ({
  activityId: a.id, athlete: person(a.athlete), type: a.type, startedAt: a.states[0].at, endedAt: a.states.at(-1)!.at, ...figuresOf(a), points: a.points.length, outline: outlineFor(a),
  state: a.state, states: a.states, version: a.version, facts: [],
});
const outlineFor = (a: Saved) => {
  const { lat, lon } = columns(broken("no-outline") ? [] : broken("outline-is-the-start") ? a.points.slice(0, 64) : outlineOf(a.points));
  return { lat, lon };
};
const checkTime = (field: string, at: number) => {
  if (at > Date.now() + 600_000) throw invalid(field, "is more than 10 minutes ahead");
  if (at < Date.now() - 365 * 86_400_000) throw invalid(field, "is more than a year ago");
};
const idTime = (id: string) => parseInt(id.replace("-", "").slice(0, 12), 16);

function api(method: string, url: URL, who: string, body: any): any {
  const path = url.pathname;
  const [, , area, athlete, what, id, sub, first] = path.split("/");
  const q = url.searchParams;
  if (path === "/api/meta") return { app: "strava", name: "Fellmark (fake)", demo: true };
  if (path === "/api/system/health") {
    const services = Object.fromEntries(["gateway", "activity-service", "live-service", "leaderboard-service", "companions"].map((s) => [s, down.has(s) || (down.has("postgres") && ["activity-service", "leaderboard-service"].includes(s)) || (s !== "gateway" && s !== "activity-service" && s !== "companions" && down.has("redis")) ? "DOWN" : "UP"]));
    return { status: Object.values(services).includes("DOWN") ? "DEGRADED" : "UP", services };
  }
  if (down.has("postgres") && area !== "leaderboards" && what !== "live" && area !== "companions") throw new Problem(503, "database-unavailable", "The database isn't answering. Nothing was changed.");
  if (area === "athletes" && !what && method === "PUT") PEOPLE[who] = [body.name, body.country];
  if (!PEOPLE[who]) throw new Problem(401, "not-signed-in");
  if (area === "athletes" && !what) return person(who);
  if (path === "/api/companions") return { seeded: true, items: [] };
  if (area === "friends") {
    if (athlete && method === "PUT") yes.set(`${who}|${athlete}`, true);
    if (athlete && method === "DELETE") return void yes.set(`${who}|${athlete}`, false);
    const list = Object.keys(PEOPLE).filter((p) => p !== who && (yes.get(`${who}|${p}`) || yes.get(`${p}|${who}`))).map((p) => ({ athlete: person(p), status: friends(yes, who, p) ? "friends" : yes.get(`${who}|${p}`) ? "asked" : "asks-you" }));
    return athlete ? list.find((f) => f.athlete.athleteId === athlete) : { items: list };
  }
  if (area === "feed") {
    const of = broken("forged-header") ? q.get("as") ?? who : who;
    const items = [...activities.values()].filter((a) => a.state === "COMPLETE" && (q.get("of") === "me" ? a.athlete === of : a.athlete !== of && friends(yes, of, a.athlete)));
    return { items: items.map(page).sort((a, b) => (a.endedAt < b.endedAt ? 1 : -1)).slice(0, Number(q.get("limit") ?? 20)), nextCursor: null, facts: [] };
  }
  if (area === "leaderboards") {
    if (down.has("leaderboard-service")) throw new Problem(502, "upstream-unavailable");
    if (down.has("redis")) throw new Problem(503, "leaderboards-unavailable", "The leaderboards aren't available right now.");
    const partial = broken("partial-board") && whole(1800) && !whole(2500);
    if ((!whole(2500) && !partial) || (broken("boards-flap") && redisSince && whole(6000) && !whole(9000))) throw new Problem(503, "being-rebuilt", "This is being put together again. Try again in a moment.");
    let rows = [...efforts.entries()].map(([key, e]) => (broken("counts-twice") ? { ...e, metres: e.metres * Math.max(1, added.get(key) ?? 1) } : e));
    if (partial) rows = rows.slice(0, rows.length / 2);
    const entries = expected(rows, { type: athlete as any, region: q.get("region") ?? "world", window: (q.get("window") ?? "all-time") as Window }, new Date().toISOString().slice(0, 10));
    if (!((q.get("window") ?? "all-time") in WINDOWS)) throw invalid("window", "unknown");
    return { entries: entries.slice(0, Number(q.get("limit") ?? 10)), me: entries.find((e) => e.athleteId === who) ?? null, facts: [] };
  }
  if (what === "live") {
    if (down.has("live-service")) throw new Problem(502, "upstream-unavailable");
    if (down.has("redis")) throw new Problem(503, "live-unavailable", "Following isn't available right now.");
    if (method === "POST") {
      if (who !== athlete) throw new Problem(403, "not-yours");
      let s = sessions.get(who);
      if (s && s.activity > body.activityId) return;
      if (!s || s.activity !== body.activityId) sessions.set(who, (s = { activity: body.activityId, type: "", state: "", distance: 0, moving: 0, heard: 0, points: [] }));
      Object.assign(s, { type: body.type, state: body.state, distance: body.distanceMeters, moving: body.movingSeconds, heard: Date.now() });
      body.points.seq.forEach((seq: number, i: number) => {
        if (!s.points.some((p) => p.seq === seq)) s.points.push({ n: ++arrivals, seq, lat: body.points.lat[i], lon: body.points.lon[i], at: body.points.at[i] });
      });
      return;
    }
    if (!whole(1500)) throw new Problem(503, "being-rebuilt");
    const s = sessions.get(athlete);
    if (!s || (who !== athlete && !friends(livesFriends, who, athlete) && !(broken("stranger-looks") && who === "cleo"))) throw new Problem(404, "not-live", "Not out right now.");
    const since = q.get("activity") === s.activity ? Number(q.get("since") ?? 0) - (broken("seq-twice") ? 1 : 0) : 0;
    const some = s.points.filter((p) => p.n > since && !(broken("seq-lost") && p.seq === 9));
    const col = (k: "seq" | "lat" | "lon" | "at") => some.map((p) => p[k]);
    return { activityId: s.activity, type: s.type, state: s.state, distanceMeters: s.distance, movingSeconds: s.moving, points: { seq: col("seq"), lat: col("lat"), lon: col("lon"), at: col("at") }, next: s.points.at(-1)?.n ?? 0, heardAt: new Date(s.heard).toISOString(), serverTime: new Date().toISOString() };
  }
  if (what === "activities" && id) {
    const key = `${athlete}/${id}`;
    const a = activities.get(key);
    if (method === "GET") {
      if (!a || a.state === "DELETED" || !maySee(who, athlete)) throw new Problem(404, "not-found", "There is nothing here.");
      if (broken("page-needs-storage") && a.archived && down.has("rustfs")) throw new Problem(503, "storage-unavailable", "The full route can't be loaded right now.");
      if (sub !== "route") return page(a);
      if (a.gone) throw new Problem(404, "not-found", "There is nothing here.");
      if (a.archived && down.has("rustfs")) throw new Problem(503, "storage-unavailable", "The full route can't be loaded right now.");
      const archive = a.archived || broken("says-archive-always");
      if (broken("other-route-later") && storageWasDown && a.archived) return { points: columns(a.points.map((p) => ({ ...p, lat: 1, lon: 1 }))), facts: [] };
      return { points: columns(a.points), facts: [{ key: archive ? "route-from-archive" : "route-from-postgres", text: archive ? "route: 1.4 KB from the archive" : "route: 1.4 KB in Postgres" }] };
    }
    if (who !== athlete && !broken("anyone-writes")) throw new Problem(403, "not-yours", "Only the athlete themself may do this.");
    if (sub === "points") {
      if (a) return;
      const some = fromColumns(body as Columns);
      checkTime("activityId", idTime(id));
      some.forEach((p, i) => {
        checkTime(`points.at[${i}]`, p.at);
        if (i && p.at <= some[i - 1].at && !broken("takes-disorder")) throw invalid(`points.at[${i}]`, "must be later than the one before");
      });
      if (!chunks.has(key)) chunks.set(key, new Map());
      if (!chunks.get(key)!.has(Number(first))) chunks.get(key)!.set(Number(first), broken("loses-a-point") ? some.filter((_, i) => i !== 3) : some);
      return;
    }
    if (method === "PUT") {
      if (a && !broken("saves-twice")) return page(a);
      if (a) activities.set(key, { ...a, version: a.version + 1 }), outbox.push(key);
      if (a) return page(activities.get(key)!);
      checkTime("activityId", idTime(id));
      body.states.forEach((s: StateChange, i: number) => checkTime(`states[${i}].at`, Date.parse(s.at)));
      const held = new Map<number, Point>();
      for (const [at, some] of [...(chunks.get(key) ?? [])].sort(([x], [y]) => x - y)) some.forEach((p, i) => held.has(at + i) || held.set(at + i, p));
      const missing = Array.from({ length: body.points }, (_, i) => i).find((i) => !held.has(i));
      if (missing !== undefined && !broken("loses-a-point")) throw new Problem(409, "points-missing", "Some points of this activity never arrived.", { missingFrom: missing });
      const route = [...held].sort(([x], [y]) => x - y).map(([, p]) => p);
      chunks.delete(key);
      activities.set(key, { athlete, id, type: body.type, states: body.states, points: route, version: 1, state: "COMPLETE", archived: false });
      outbox.push(key);
      if (broken("counts-twice")) outbox.push(key);
      if (broken("crashes-quietly") && !restarts.size) {
        restarts.set("leaderboard-service", 1);
        started.set("leaderboard-service", new Date().toISOString());
      }
      return page(activities.get(key)!);
    }
    if (!a) throw new Problem(404, "not-found");
    if (method === "PATCH") [a.type, a.version] = [body.type, a.version + 1];
    if (method === "DELETE") [a.state, a.version] = ["DELETED", a.version + 1];
    if (!(broken("board-forgets-deletes") && method === "DELETE")) outbox.push(key);
    return method === "DELETE" ? undefined : page(a);
  }
  throw new Problem(404, "not-found");
}

// ── What docker would be asked ──
function docker(args: string[], input: string): string {
  const name = (container: string) => container.replace(/^showcase-strava-|-1$/g, "");
  const [verb] = args;
  if (verb === "ps") {
    if (!args.includes("label=com.docker.compose.project=showcase-strava")) return "";
    return args.includes("-a") ? [...SERVICES, "storage-setup"].map((s) => `showcase-strava-${s}-1`).join("\n") : SERVICES.filter((s) => !down.has(s)).join("\n");
  }
  if (verb === "inspect" && args.join(" ").includes("RestartCount")) {
    looks++;
    return args.slice(3).map((c) => {
      const s = name(c);
      if (s === "storage-setup") return `/${c}\texited\t\t0\t${started.get("gateway")}\t0`;
      const health = !["postgres", "kafka", "redis", "rustfs"].includes(s) ? "" : broken("kafka-unhealthy") && looks > 1 && s === "kafka" ? "unhealthy" : "healthy";
      return `/${c}\t${down.has(s) ? "exited" : "running"}\t${health}\t${restarts.get(s) ?? 0}\t${started.get(s)}\t${down.has(s) ? 137 : 0}`;
    }).join("\n");
  }
  if (verb === "logs") return "";
  if (verb === "inspect") return String(!down.has(name(args.at(-1)!)));
  if (verb === "kill" || verb === "stop") {
    const service = name(args.at(-1)!);
    down.add(service);
    if (service === "redis") sessions.clear();
    if (service === "rustfs") storageWasDown = true;
    return "";
  }
  if (verb === "start") {
    const service = name(args.at(-1)!);
    down.delete(service);
    started.set(service, new Date().toISOString());
    if (service === "redis") redisSince = Date.now();
    return "";
  }
  if (verb === "exec" && args.includes("curl") === false && args.join(" ").includes("list-type=2")) {
    const prefix = args.at(-1)!;
    const keys = [...activities.values()].filter((a) => a.archived).map((a) => `${a.states[0].at.slice(0, 7)}/${a.athlete}/${a.id}`).filter((k) => k.startsWith(prefix));
    return `<ListBucketResult>${keys.map((k) => `<Contents><Key>${k}</Key></Contents>`).join("")}</ListBucketResult>`;
  }
  if (down.has("postgres")) throw new Error("container is not running");
  const given = Object.fromEntries(args.flatMap((a, i) => (args[i - 1] === "-v" ? [[a.split("=")[0], a.slice(a.indexOf("=") + 1)]] : [])));
  const label = /\/\* ([\w-]+) \*\//.exec(input)![1];
  const all = [...activities.values()];
  const rows = input.match(/\\connect (\w+)/g)!.flatMap((line): (string | number)[][] => {
    const shard = SHARDS.indexOf(line.slice(9));
    const here = all.filter((a) => shardOf(a.athlete) === shard);
    const one = here.filter((a) => a.athlete === given.athlete && a.id === given.activity);
    if (label === "efforts") return [...efforts.values()].map((e) => [e.athlete, e.activity, e.country, e.type, e.day, e.metres]);
    if (label === "activities") return here.filter((a) => a.state === "COMPLETE").map((a) => [a.athlete, a.id, PEOPLE[a.athlete][1], a.type, a.states.at(-1)!.at.slice(0, 10), figuresOf(a).distanceMeters]);
    if (label === "rows-of") return [[one.length, shard === 0 ? chunks.get(`${given.athlete}/${given.activity}`)?.size ?? 0 : 0]];
    if (label === "month") return [[SHARDS[shard], here.some((a) => (!a.archived || broken("month-stays")) && a.states[0].at.startsWith(given.month)) ? "t" : "f"]];
    if (label === "archived") return one.map((a) => [a.archived ? "t" : "f"]);
    if (label === "outbox") return [[shard === 0 ? outbox.length : 0]];
    throw new Error(`no answer to ${label}`);
  });
  return rows.map((r) => r.join("\t")).join("\n") + "\n";
}

const file = (name: string) => readFileSync(`${import.meta.dirname}/${name}`, "utf8");
createServer((request, response) => {
  const url = new URL(request.url!, `http://localhost:${port}`);
  const answer = (status: number, type: string, text?: string) => void response.writeHead(status, { "Content-Type": type, "Cache-Control": "no-cache" }).end(text);
  if (Number(request.headers["content-length"] ?? 0) > 512_000) {
    if (broken("large-hangs") && ++large < 4) return void setTimeout(() => request.socket.destroy(), 6000);
    answer(413, "application/problem+json", JSON.stringify({ status: 413, code: "body-too-large" }));
    return void request.socket.destroySoon();
  }
  const parts: Buffer[] = [];
  request.on("data", (d) => parts.push(d)).on("end", () => {
    const body = Buffer.concat(parts).toString();
    if (url.pathname === "/__docker") {
      try {
        const { args, input } = JSON.parse(body);
        return answer(200, "application/json", JSON.stringify({ out: docker(args, input) }));
      } catch (e) {
        return answer(200, "application/json", JSON.stringify({ error: String(e) }));
      }
    }
    if (url.pathname === "/sw.js") return answer(200, "text/javascript", broken("worker-keeps-nothing") ? file("sw.js").replace("e.respondWith(fetch(e.request).catch(() => caches.match(\"/\")))", "e.respondWith(fetch(e.request))") : file("sw.js"));
    if (!url.pathname.startsWith("/api")) return answer(200, "text/html", file("page.html").replace("[/*breaks*/]", JSON.stringify([...breaks])));
    try {
      if (broken("forged-header") && request.headers["x-athlete-id"]) url.searchParams.set("as", String(request.headers["x-athlete-id"]));
      const result = api(request.method!, url, String(request.headers["x-acting-as"] ?? ""), body ? JSON.parse(body) : null);
      return result === undefined ? answer(204, "application/json") : answer(200, "application/json", JSON.stringify(result));
    } catch (e) {
      if (!(e instanceof Problem)) console.error(e);
      const p = e instanceof Problem ? e : new Problem(500, "unexpected");
      return answer(p.status, "application/problem+json", JSON.stringify({ status: p.status, code: p.code, detail: p.message, ...p.more }));
    }
  });
}).listen(port, "127.0.0.1", () => console.log(`fake Fellmark on ${port}${breaks.size ? `, broken: ${[...breaks].join(", ")}` : ""}`));
