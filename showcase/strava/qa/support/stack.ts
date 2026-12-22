import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { K3D, PROJECT } from "./env.ts";
import * as cluster from "./cluster.ts";

// What only the outside can see and do, with the names of contracts/README.md, "Names QA relies on". Through docker on compose; on
// k3d the same functions go through cluster.ts.

export const container = (service: string, copy = 1) => `${PROJECT}-${service}-${copy}`;
export const SHARDS = [0, 1, 2, 3].map((n) => `activity_${n}`);

/** docker, without holding up the browsers or the positions. For compose's containers. */
export function docker(args: string[], options: { input?: string; seconds?: number } = {}): Promise<string> {
  if (K3D) throw new Error(`this knows compose only: docker ${args.slice(0, 2).join(" ")}`);
  return command("docker", args, options);
}
export function command(name: string, args: string[], { input, seconds = 30 }: { input?: string; seconds?: number } = {}): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = execFile(name, args, { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`${name} ${args.slice(0, name === "docker" ? 2 : 8).join(" ")}: ${stderr.trim().slice(-500) || error.message.split("\n")[0]}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

export const isRunning = async (service: string) => K3D ? cluster.isRunning(service) : (await docker(["inspect", "-f", "{{.State.Running}}", container(service)])).trim() === "true";
/** SIGKILL: no graceful shutdown. Compose doesn't start it again. */
export const kill = async (service: string, copy = 1) => void (await (K3D ? cluster.kill(service, copy) : docker(["kill", container(service, copy)])));
/** SIGTERM, with time for the services' own shutdown. */
export const stop = async (service: string, copy = 1) => void (await (K3D ? cluster.stop(service) : docker(["stop", "-t", "30", container(service, copy)], { seconds: 60 })));
export const start = async (service: string, copy = 1) => void (await (K3D ? cluster.start(service) : docker(["start", container(service, copy)])));

/** How a container of the project stands. `health` is empty for those without a healthcheck: the gateway's /api/system/health knows about them. */
export interface Container {
  name: string;
  status: string;
  health: string;
  restarts: number;
  startedAt: string;
  exit: number;
}
export const SERVICES = ["gateway", "activity-service", "live-service", "leaderboard-service", "companions", "postgres", "kafka", "redis", "rustfs", "jaeger"];
const LOOK = "{{.Name}}\t{{.State.Status}}\t{{if .State.Health}}{{.State.Health.Status}}{{end}}\t{{.RestartCount}}\t{{.State.StartedAt}}\t{{.State.ExitCode}}";

export async function look(names: string[]): Promise<Container[]> {
  if (K3D) return (await cluster.containers()).filter((c) => names.includes(c.name));
  return (await docker(["inspect", "-f", LOOK, ...names])).split("\n").filter(Boolean).map((line) => {
    const [name, status, health, restarts, startedAt, exit] = line.split("\t");
    return { name: name.replace(/^\//, ""), status, health, restarts: Number(restarts), startedAt, exit: Number(exit) };
  });
}
export async function containers(): Promise<Container[]> {
  if (K3D) return cluster.containers();
  const names = (await docker(["ps", "-a", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--format", "{{.Names}}"])).split("\n").filter(Boolean);
  return names.length ? look(names) : [];
}

/** What isn't as it should be: every container runs and is healthy; storage-setup has done its work and ended. */
export function unwell(all: Container[]): string[] {
  const missing = SERVICES.map((s) => container(s)).filter((name) => !all.some((c) => c.name === name)).map((name) => `${name} isn't there`);
  return [...missing, ...all.flatMap((c) => {
    if (c.name === container("storage-setup")) return c.status === "exited" && c.exit === 0 ? [] : [`${c.name} is ${c.status} (${c.exit})`];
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

// ── Postgres ──
/** In psql as its administrator, one query for each of the databases, in one session. Rows of columns, as text. Values go in as :'name'. */
export async function sql(databases: string[], query: string, values: Record<string, string> = {}): Promise<string[][]> {
  const given = Object.entries(values).flatMap(([k, v]) => ["-v", `${k}=${v}`]);
  const script = databases.map((d) => `\\connect ${d}\n${query.trim().replace(/;$/, "")};\n`).join("");
  const psql = ["psql", "-U", "postgres", "-d", "postgres", "-X", "-q", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", ...given];
  const out = await (K3D ? cluster.inside("postgres", psql, script) : docker(["exec", "-i", container("postgres"), ...psql], { input: script }));
  return out.split("\n").filter(Boolean).map((line) => line.split("\t"));
}

/** How many rows there are of an activity, on all shards: they are named by athlete and id, never by the id alone. */
export async function rowsOf(athlete: string, activity: string) {
  const found = await sql(SHARDS, `/* rows-of */ SELECT (SELECT count(*) FROM activities WHERE athlete_id = :'athlete' AND id = :'activity'::uuid),
    (SELECT count(*) FROM upload_chunks WHERE athlete_id = :'athlete' AND activity_id = :'activity'::uuid)`, { athlete, activity });
  if (found.length !== SHARDS.length) throw new Error(`${found.length} shards answered`);
  return { activities: found.reduce((s, r) => s + Number(r[0]), 0), chunks: found.reduce((s, r) => s + Number(r[1]), 0) };
}

/** Shards that still have the partition of a month ("2026-07"). */
export async function shardsWithMonth(month: string) {
  const found = await sql(SHARDS, `/* month */ SELECT current_database(), to_regclass('routes_' || replace(:'month', '-', '_')) IS NOT NULL`, { month });
  if (found.length !== SHARDS.length) throw new Error(`${found.length} shards answered`);
  return found.filter(([, there]) => there === "t").map(([shard]) => shard);
}
export const isArchived = async (athlete: string, activity: string) =>
  (await sql(SHARDS, `/* archived */ SELECT archived FROM activities WHERE athlete_id = :'athlete' AND id = :'activity'::uuid`, { athlete, activity })).some(([a]) => a === "t");
/** Events that Kafka hasn't taken yet. */
export const waitingEvents = async () => (await sql(SHARDS, "/* outbox */ SELECT count(*) FROM outbox")).reduce((s, [n]) => s + Number(n), 0);

/** The shard an athlete is on: MD5, its first 8 bytes unsigned, modulo 4. */
export const shardOf = (athlete: string) => Number(createHash("md5").update(athlete).digest().readBigUInt64BE() % 4n);

// ── Storage ──
/** The keys below a prefix of the bucket. */
export async function stored(prefix: string): Promise<string[]> {
  const list = ["sh", "-c",
    `curl -sS --fail-with-body --max-time 10 --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/routes?list-type=2&prefix=$1"`, "sh", prefix];
  const xml = await (K3D ? cluster.inside("rustfs", list) : docker(["exec", container("rustfs"), ...list]));
  if (!xml.includes("<ListBucketResult")) throw new Error(`storage didn't list ${prefix}`);
  return [...xml.matchAll(/<Key>([^<]*)<\/Key>/g)].map(([, key]) => key);
}
