import { randomBytes } from "node:crypto";
import { request } from "node:http";
import { BASE_URL } from "./env.ts";
import { columns, Course, figures, points, type Columns, type Point, type StateChange } from "./geo.ts";

// The public API as one athlete (contracts/openapi/public-api.yaml). Without Playwright, so that the scripts in load/ and
// exploratory/ use the same.

export type Type = "RUN" | "RIDE";
export interface Fact {
  key: string;
  text: string;
}
export interface Activity {
  activityId: string;
  athlete: { athleteId: string; name: string; country: string };
  type: Type;
  startedAt: string;
  endedAt: string;
  distanceMeters: number;
  movingSeconds: number;
  elapsedSeconds: number;
  points: number;
  outline: { lat: number[]; lon: number[] };
  state?: "COMPLETE" | "DELETED";
  states?: StateChange[];
  version?: number;
  facts?: Fact[];
}
export interface Answer {
  status: number;
  body: any; // the JSON, or null
  trace?: string;
}

/** Hears of every call, so that a journey can write the trace ids down. */
export const heard: { by: (line: string, method: string) => void } = { by: () => {} };

/** One call. An answer that comes before the body is through counts (413), whatever happens to the connection then. */
export function send(method: string, path: string, { as, body, headers = {}, seconds = 10 }: { as?: string; body?: string; headers?: Record<string, string>; seconds?: number } = {}): Promise<Answer> {
  return new Promise((resolve, reject) => {
    const given = { ...(as ? { "X-Acting-As": as } : {}), ...(body === undefined ? {} : { "Content-Type": "application/json", "Content-Length": String(Buffer.byteLength(body)) }), ...headers };
    const call = request(new URL(path, BASE_URL), { method, headers: given, signal: AbortSignal.timeout(seconds * 1000), agent: false }, (response) => {
      const parts: Buffer[] = [];
      let done = false;
      const finish = (error?: Error) => {
        if (done) return;
        done = true;
        const text = Buffer.concat(parts).toString();
        let json: any = null;
        try {
          json = text ? JSON.parse(text) : null;
        } catch {
          return reject(error ?? new Error(`${method} ${path}: ${response.statusCode}, and no JSON: ${text.slice(0, 80)}`));
        }
        const trace = response.headers["x-trace-id"] as string | undefined;
        heard.by(`${as ?? "nobody"}: ${method} ${path} -> ${response.statusCode}${trace ? ` trace ${trace}` : ""}`, method);
        resolve({ status: response.statusCode!, body: json, trace });
      };
      response.on("data", (d) => parts.push(d)).on("end", () => finish()).on("error", finish);
    });
    call.on("error", (e) => setImmediate(() => reject(new Error(`${method} ${path}: no answer (${e.message})`)))); // after an answer this changes nothing
    call.end(body);
  });
}

/** What a phone would save. */
export interface Ride {
  id: string;
  type: Type;
  states: StateChange[];
  points: Point[];
}

/** A UUIDv7 made at this moment (recording.md: its time is the start). */
export function uuid7(start: number): string {
  const bytes = randomBytes(16);
  bytes.writeUIntBE(start, 0, 6);
  bytes[6] = 0x70 | (bytes[6] & 0x0f);
  bytes[8] = 0x80 | (bytes[8] & 0x3f);
  return bytes.toString("hex").replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, "$1-$2-$3-$4-$5");
}

const iso = (ms: number) => new Date(ms).toISOString();

/** A ride without a pause that ends at `end`: a point every 2 s, at 8 m/s. */
export function madeUp({ count, end = Date.now() - 1000, type = "RIDE", course = new Course() }: { count: number; end?: number; type?: Type; course?: Course }): Ride {
  const start = end - count * 2000;
  const made = Array.from({ length: count }, (_, i) => ({ ...(i ? course.go(16) : course.place), at: start + i * 2000 }));
  return { id: uuid7(start), type, states: [{ state: "STARTED", at: iso(start) }, { state: "COMPLETE", at: iso(end) }], points: made };
}

/**
 * A server may answer and hang up while the body is still being sent, and then the answer is sometimes lost with the connection (14 of 300
 * against checks/fake). So after a connection that was reset at once it is asked again, twice at most. Anything slower is a hang: that is the app's fault.
 */
export async function askedAgainAfterReset(fn: () => Promise<Answer>): Promise<Answer & { resets: number }> {
  for (let resets = 0; ; resets++) {
    const began = Date.now();
    try {
      return { ...(await fn()), resets };
    } catch (e) {
      const took = Date.now() - began;
      if (resets === 2 || took > 2000 || !/ECONNRESET|EPIPE|socket hang up/.test((e as Error).message)) throw new Error(`${(e as Error).message}, after ${took} ms, ${resets} resets before it`);
    }
  }
}

export class Athlete {
  readonly id: string;

  constructor(id: string) {
    this.id = id;
  }

  call = (method: string, path: string, body?: unknown, options: { headers?: Record<string, string>; seconds?: number } = {}) =>
    send(method, path, { as: this.id, body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body), ...options });

  /** The answer's body; anything but a 2xx is an error. */
  async json<T = any>(method: string, path: string, body?: unknown): Promise<T> {
    const answer = await this.call(method, path, body);
    if (answer.status < 200 || answer.status > 299) throw new Error(`${this.id}: ${method} ${path} -> ${answer.status} ${answer.body?.code ?? ""}`);
    return answer.body as T;
  }

  // ── Activities ──
  static path = (athlete: string, id: string) => `/api/athletes/${athlete}/activities/${id}`;

  activity = (athlete: string, id: string) => this.json<Activity>("GET", Athlete.path(athlete, id));
  route = async (athlete: string, id: string): Promise<Point[]> => points((await this.json<{ points: Columns }>("GET", `${Athlete.path(athlete, id)}/route`)).points);
  feed = async (of: "friends" | "me" = "friends", limit = 50) => (await this.json<{ items: Activity[] }>("GET", `/api/feed?of=${of}&limit=${limit}`)).items;

  putPoints = (ride: Ride, first: number, some: Point[], under = this.id) => this.call("PUT", `${Athlete.path(under, ride.id)}/points/${first}`, columns(some));
  complete = (ride: Ride, under = this.id) => this.call("PUT", Athlete.path(under, ride.id), { type: ride.type, states: ride.states, points: ride.points.length });

  /** Saves like a phone, in chunks; throws if it is refused. */
  async save(ride: Ride, chunk = 1000): Promise<Activity> {
    for (let first = 0; first < ride.points.length; first += chunk) {
      const { status, body } = await this.putPoints(ride, first, ride.points.slice(first, first + chunk));
      if (status !== 204) throw new Error(`${this.id}: points from ${first} -> ${status} ${body?.code ?? ""}`);
    }
    const { status, body } = await this.complete(ride);
    if (status !== 200) throw new Error(`${this.id}: complete -> ${status} ${body?.code ?? ""}`);
    return body;
  }

  // ── Friends ──
  friends = async () => (await this.json<{ items: { athlete: { athleteId: string }; status: string }[] }>("GET", "/api/friends")).items;
  stands = async (other: string) => (await this.friends()).find((f) => f.athlete.athleteId === other)?.status ?? null;
  befriend = (other: string) => this.json("PUT", `/api/friends/${other}`);
  unfriend = (other: string) => this.json("DELETE", `/api/friends/${other}`);

  // ── Live ──
  follow = (athlete: string, cursor?: { activity: string; since: number }) =>
    this.call("GET", `/api/athletes/${athlete}/live${cursor ? `?activity=${cursor.activity}&since=${cursor.since}` : ""}`, undefined, { seconds: 4 });

  /** One update about a ride of its first `recorded` points, carrying those from `since` on. */
  share = (ride: Ride, recorded: number, since: number, state: "RECORDING" | "FINISHED" = "RECORDING") => {
    const some = ride.points.slice(since, recorded);
    const { distanceMeters, movingSeconds } = figures(ride.points.slice(0, recorded), [ride.states[0]], iso(ride.points[recorded - 1].at));
    return this.call("POST", `/api/athletes/${this.id}/live`, { activityId: ride.id, type: ride.type, state, distanceMeters, movingSeconds, points: { seq: some.map((_, i) => since + i), ...columns(some) } }, { seconds: 2 });
  };
}

export const health = async () => (await send("GET", "/api/system/health")).body as { status: string; services: Record<string, string> };
export const ready = async (service: string) => (await health()).services[service] === "UP";
export const everyServiceIsReady = async () => (await health()).status === "UP";
