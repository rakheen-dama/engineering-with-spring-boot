import { execFile } from "node:child_process";
import { PROJECT } from "./env.ts";

// What only the outside can see and do, through docker, with the names of contracts/README.md, "Names QA relies on".

export const container = (service: string, copy = 1) => `${PROJECT}-${service}-${copy}`;
export const REDIS = ["redis-1", "redis-2", "redis-3"]; // shards 0, 1 and 2, in this order

/** docker, without holding up the browsers. */
export function docker(args: string[], { input, seconds = 30 }: { input?: string; seconds?: number } = {}): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = execFile("docker", args, { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`docker ${args.slice(0, 2).join(" ")}: ${stderr.trim().slice(-500) || error.message.split("\n")[0]}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

export const isRunning = async (service: string, copy = 1) => (await docker(["inspect", "-f", "{{.State.Running}}", container(service, copy)])).trim() === "true";
/** SIGKILL: no graceful shutdown. Compose doesn't start it again. */
export const kill = async (service: string, copy = 1) => void (await docker(["kill", container(service, copy)]));
export const start = async (service: string, copy = 1) => void (await docker(["start", container(service, copy)]));

/** How a container of the project stands. `health` is empty for those without a healthcheck: /api/system/health knows about them. */
export interface Container {
  name: string;
  status: string;
  health: string;
  restarts: number;
  startedAt: string;
  exit: number;
}
export const SERVICES = ["gateway", "ride-service", "location-service", "matching-service", "city", "postgres", "kafka", ...REDIS, "temporal", "temporal-ui", "jaeger"];
/** They do their work once and end. */
export const SETUP = ["temporal-schema", "temporal-namespace"];
const LOOK = "{{.Name}}\t{{.State.Status}}\t{{if .State.Health}}{{.State.Health.Status}}{{end}}\t{{.RestartCount}}\t{{.State.StartedAt}}\t{{.State.ExitCode}}";

export async function look(names: string[]): Promise<Container[]> {
  return (await docker(["inspect", "-f", LOOK, ...names])).split("\n").filter(Boolean).map((line) => {
    const [name, status, health, restarts, startedAt, exit] = line.split("\t");
    return { name: name.replace(/^\//, ""), status, health, restarts: Number(restarts), startedAt, exit: Number(exit) };
  });
}
export async function containers(): Promise<Container[]> {
  const names = (await docker(["ps", "-a", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--format", "{{.Names}}"])).split("\n").filter(Boolean);
  return names.length ? look(names) : [];
}

/** What isn't as it should be: every container runs and is healthy, and the setup jobs have ended well. */
export function unwell(all: Container[]): string[] {
  const missing = SERVICES.map((s) => container(s)).filter((name) => !all.some((c) => c.name === name)).map((name) => `${name} isn't there`);
  return [...missing, ...all.flatMap((c) => {
    if (SETUP.some((s) => c.name === container(s))) return c.status === "exited" && c.exit === 0 ? [] : [`${c.name} is ${c.status} (${c.exit})`];
    return c.status === "running" && ["", "healthy"].includes(c.health) ? [] : [`${c.name} is ${c.status}${c.health ? `, ${c.health}` : ""}`];
  })];
}

/** Containers that ended by themselves and were brought back by compose, or are gone, since they were looked at. */
export const cameBack = (before: Container[], now: Container[]): string[] =>
  before.flatMap((b) => {
    const n = now.find((c) => c.name === b.name);
    if (!n) return [`${b.name} is gone`];
    return n.restarts !== b.restarts || n.startedAt !== b.startedAt ? [`${b.name} crashed and came back: ${b.restarts} restarts, started ${b.startedAt}; now ${n.restarts}, ${n.startedAt}`] : [];
  });

// ── The database `rides` (contracts/rides.md, "Tables") ──

/** In psql as its administrator. Rows of columns, as text; null is empty. Values go in as :'name'. */
export async function sql(query: string, values: Record<string, string> = {}): Promise<string[][]> {
  const given = Object.entries(values).flatMap(([k, v]) => ["-v", `${k}=${v}`]);
  const out = await docker(["exec", "-i", container("postgres"), "psql", "-U", "postgres", "-d", "rides", "-X", "-q", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", ...given], { input: `${query.trim()};\n` });
  return out.split("\n").filter(Boolean).map((line) => line.split("\t"));
}

// Times are the database's, in ms with its microseconds: compared with each other only, never with this machine's clock.
const ms = (column: string) => `(extract(epoch FROM ${column}) * 1000)::numeric(20,3)`;
const time = (text: string) => (text === "" ? null : Number(text));

export interface OfferRow {
  id: string;
  ride: string;
  driver: string;
  offeredAt: number;
  expiresAt: number;
  answeredAt: number | null;
  outcome: "ACCEPTED" | "DECLINED" | "WITHDRAWN" | null;
}
export interface RideRow {
  id: string;
  fare: string;
  rider: string;
  status: string;
  driver: string | null;
  requestedAt: number;
  matchBy: number;
  matchedAt: number | null;
  endedAt: number | null;
}

export const databaseNow = async () => Number((await sql(`/* now */ SELECT ${ms("clock_timestamp()")}`))[0][0]);

/** Every offer made since a moment of the database's clock, in order. */
export const offersSince = async (since: number): Promise<OfferRow[]> =>
  (await sql(`/* offers */ SELECT id, ride_id, driver_id, ${ms("offered_at")}, ${ms("expires_at")}, ${ms("answered_at")}, outcome FROM offers
    WHERE offered_at >= to_timestamp(:'since'::numeric / 1000) ORDER BY offered_at, id`, { since: String(since) }))
    .map(([id, ride, driver, offered, expires, answered, outcome]) => ({ id, ride, driver, offeredAt: Number(offered), expiresAt: Number(expires), answeredAt: time(answered), outcome: (outcome || null) as OfferRow["outcome"] }));

/** Every ride requested since then. */
export const ridesSince = async (since: number): Promise<RideRow[]> =>
  (await sql(`/* rides */ SELECT id, fare_id, rider_id, status, driver_id, ${ms("requested_at")}, ${ms("match_by")}, ${ms("matched_at")}, ${ms("ended_at")} FROM rides
    WHERE requested_at >= to_timestamp(:'since'::numeric / 1000) ORDER BY requested_at, id`, { since: String(since) }))
    .map(([id, fare, rider, status, driver, requested, matchBy, matched, ended]) => ({ id, fare, rider, status, driver: driver || null, requestedAt: Number(requested), matchBy: Number(matchBy), matchedAt: time(matched), endedAt: time(ended) }));

/** A ride's whole row, every column, as one text: whether anything about it has changed. */
export const rideRow = async (ride: string) => (await sql(`/* ride-row */ SELECT to_jsonb(r) FROM rides r WHERE id = :'ride'::uuid`, { ride })).map((r) => r.join("\t")).join("\n");

/** Whether this driver's row holds an offer whose time is over: that is the rest (contracts/rides.md, "Making an offer"). */
export const rests = async (driver: string) => (await sql(`/* rests */ SELECT count(*) FROM drivers WHERE driver_id = :'driver' AND offer_until <= clock_timestamp()`, { driver }))[0][0] !== "0";
