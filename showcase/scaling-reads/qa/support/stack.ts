import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { once } from "node:events";
import { K3D, PROJECT } from "./env.ts";
import * as cluster from "./cluster.ts";

// What only the outside can see and do, for the journeys and the exploratory scripts alike: statements counted by Postgres,
// commands seen by Redis, containers killed and frozen. Through docker on compose; on k3d the same functions go through cluster.ts.
// They block until it is done: what comes next in a journey must not begin before.

export const command = (name: string, ...args: string[]) =>
  execFileSync(name, args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], maxBuffer: 64 << 20, timeout: 60_000 });
export const nap = (ms: number) => void Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);

const container = (service: string) => `${PROJECT}-${service}-1`;
/** For what exists on compose only. */
export function docker(...args: string[]) {
  if (K3D) throw new Error(`this knows compose only: docker ${args.slice(0, 2).join(" ")}`);
  return command("docker", ...args).trim();
}

export const containers = {
  pause: (service: string) => void (K3D ? cluster.freeze(service) : docker("pause", container(service))),
  unpause: (service: string) => void (K3D ? cluster.thaw(service) : docker("unpause", container(service))),
  /** SIGKILL; it stays down. */
  kill: (service: string) => void (K3D ? cluster.kill(service) : docker("kill", container(service))),
  stop: (service: string) => void (K3D ? cluster.stop(service) : docker("stop", container(service))),
  start: (service: string) => void (K3D ? cluster.start(service) : docker("start", container(service))),
  restarts: (service: string) => (K3D ? cluster.restarts(service) : Number(docker("inspect", "-f", "{{.RestartCount}}", container(service)))),
  /** Which process it is: another one, a start or a restart changes the answer. */
  startedAt: (service: string) => (K3D ? cluster.since(service) : docker("inspect", "-f", "{{.State.StartedAt}} {{.RestartCount}} {{.State.OOMKilled}}", container(service))),
  isHealthy: (service: string) => (K3D ? cluster.healthy(service) : docker("inspect", "-f", "{{.State.Health.Status}}", container(service)) === "healthy"),
  logs: (service: string, seconds: number) =>
    K3D ? cluster.logs(service, seconds) : docker("logs", "--since", `${seconds}s`, container(service)),
};

/** A command in a service's container: the program and its arguments. */
const within = (service: string, ...args: string[]): [string, string[]] =>
  K3D ? ["kubectl", cluster.exec(service, ...args)] : ["docker", ["exec", "-i", container(service), ...args]];
const inside = (service: string, ...args: string[]) => {
  const [name, all] = within(service, ...args);
  return command(name, ...all).trim();
};

/** Runs a statement as the superuser, in the app's database. */
export const sql = (statement: string) => inside("postgres", "psql", "-U", "postgres", "-d", "thistlewick", "-XAtc", statement);

/** How often the product page was read from Postgres since it started, whoever asked. */
export const queries = () =>
  Number(sql("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements WHERE query LIKE '%/* product-page */%' AND query NOT LIKE '%pg_stat_statements%'"));

// The cache's own client. Compose's container has the password in REDISCLI_AUTH, the Valkey chart's in VALKEY_PROBE_PASSWORD.
const CLI = K3D ? 'REDISCLI_AUTH="$VALKEY_PROBE_PASSWORD" valkey-cli' : "redis-cli";
const asked = (...args: string[]) => within("redis", "sh", "-c", `${CLI} "$@"`, "sh", ...args);
export const redis = (...args: string[]) => inside("redis", "sh", "-c", `${CLI} "$@"`, "sh", ...args);
/** The same without holding up this process. */
export async function redisMeanwhile(...args: string[]) {
  const [name, all] = asked(...args);
  const child = spawn(name, all, { stdio: ["ignore", "ignore", "inherit"] });
  const [code] = await once(child, "close");
  if (code !== 0) throw new Error(`${name} … ${args[0]} ended with ${code}`);
}

/** Everything Redis is asked (MONITOR), until stop(). An exec passes its own end on only through stdin, so the shell inside watches that. */
export function monitor() {
  const [name, all] = within("redis", "sh", "-c", `${CLI} MONITOR & cat >/dev/null; kill $!`);
  const child: ChildProcess = spawn(name, all);
  let seen = "", over = false;
  const closed = new Promise<void>((done) => child.once("close", () => { over = true; done(); }));
  child.stdout!.setEncoding("utf8").on("data", (text: string) => (seen += text));
  return {
    seen: () => seen,
    async stop() {
      if (over) throw new Error("MONITOR had ended before it was told to: it didn't see everything");
      child.stdin!.end();
      const late = setTimeout(() => child.kill("SIGKILL"), 10_000);
      await closed;
      clearTimeout(late);
    },
  };
}

// ── The app's management port ──
const MANAGEMENT = "http://127.0.0.1:31150";
const answers = async (path: string): Promise<(string | null)[]> => {
  if (K3D) return cluster.management(path);
  const answer = await fetch(MANAGEMENT + path).catch(() => null);
  return [answer?.ok ? await answer.text() : null];
};

/** The Prometheus endpoint of every instance of the app, one after the other. */
export async function metrics(): Promise<string> {
  const all = await answers("/actuator/prometheus");
  if (!all.length || all.includes(null)) throw new Error("an instance of the app doesn't show its metrics");
  return all.join("\n");
}

/** One metric, summed over its labels and the instances. */
export async function metric(name: string): Promise<number> {
  const lines = (await metrics()).split("\n").filter((l) => l.startsWith(`${name}{`) || l.startsWith(`${name} `));
  if (!lines.length) throw new Error(`there is no metric ${name}`);
  return lines.reduce((sum, l) => sum + Number(l.split(" ").pop()), 0);
}

/** A health group: UP if every instance says so. */
export async function probe(group: "liveness" | "readiness" | "traffic"): Promise<"UP" | "DOWN"> {
  const all = await answers(`/actuator/health/${group}`);
  return all.length && !all.includes(null) ? "UP" : "DOWN";
}
