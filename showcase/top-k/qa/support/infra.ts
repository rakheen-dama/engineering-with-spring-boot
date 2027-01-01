import { execFile } from "node:child_process";
import { pods } from "./cluster.ts";
import { K3D, PROJECT } from "./env.ts";

// What only the outside can see and do, through docker, with the names of contracts/README.md, "Names QA relies on". On k3d it only looks: nothing
// is stopped or killed there, and fixtures.ts skips the journeys that do. Jaeger is the cluster's there, not the app's.

export const container = (service: string, copy = 1) => `${PROJECT}-${service}-${copy}`;
export const SERVICES = ["gateway", "loan-ingest", "loan-counter", "top-titles", "desks", "postgres", "kafka", "redis", ...(K3D ? [] : ["jaeger"])];

/** The end of what it said. Never the command itself, which is in node's own message: a desk's pass can be among its arguments. */
const said = (stderr: string) => stderr.trim().replace(/Bearer \S+/gi, "Bearer …").slice(-500);
/** docker, without holding up the browsers. */
export function docker(args: string[], { input, seconds = 30 }: { input?: string; seconds?: number } = {}): Promise<string> {
  if (K3D) throw new Error(`nothing is stopped or killed on k3d, and docker knows nothing of it: docker ${args[0]}`);
  return new Promise((resolve, reject) => {
    const child = execFile("docker", args, { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`docker ${args.slice(0, 2).join(" ")}: ${said(stderr) || `ended with ${error.code ?? error.signal} and said nothing`}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

export const isRunning = async (service: string, copy = 1) => (await docker(["inspect", "-f", "{{.State.Running}}", container(service, copy)])).trim() === "true";
/** SIGKILL: no graceful shutdown. Compose doesn't start it again. */
export const kill = async (service: string, copy = 1) => void (await docker(["kill", container(service, copy)]));
/** SIGTERM, and as long as compose gives it. */
export const stop = async (service: string, copy = 1) => void (await docker(["stop", "-t", "30", container(service, copy)], { seconds: 45 }));
export const start = async (service: string, copy = 1) => void (await docker(["start", container(service, copy)]));
/** Frozen: it is there and says nothing. */
export const freeze = async (service: string) => void (await docker(["pause", container(service)]));
export const thaw = async (service: string) => void (await docker(["unpause", container(service)]));

export interface Container {
  name: string;
  status: string;
  health: string;
  restarts: number;
  startedAt: string;
}
const LOOK = "{{.Name}}\t{{.State.Status}}\t{{if .State.Health}}{{.State.Health.Status}}{{end}}\t{{.RestartCount}}\t{{.State.StartedAt}}";

export async function look(names: string[]): Promise<Container[]> {
  if (K3D) return (await containers()).filter((c) => names.includes(c.name));
  return (await docker(["inspect", "-f", LOOK, ...names])).split("\n").filter(Boolean).map((line) => {
    const [name, status, health, restarts, startedAt] = line.split("\t");
    return { name: name.replace(/^\//, ""), status, health, restarts: Number(restarts), startedAt };
  });
}
export async function containers(): Promise<Container[]> {
  if (K3D) return (await pods()).map((p) => ({ name: container(p.service), status: p.status, health: p.ready ? "healthy" : "not ready", restarts: p.restarts, startedAt: p.startedAt }));
  const names = (await docker(["ps", "-a", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--format", "{{.Names}}"])).split("\n").filter(Boolean);
  return names.length ? look(names) : [];
}

/** What isn't as it should be: every container runs and is healthy. */
export function unwell(all: Container[]): string[] {
  const missing = SERVICES.map((s) => container(s)).filter((name) => !all.some((c) => c.name === name)).map((name) => `${name} isn't there`);
  return [...missing, ...all.filter((c) => c.status !== "running" || !["", "healthy"].includes(c.health)).map((c) => `${c.name} is ${c.status}${c.health ? `, ${c.health}` : ""}`)];
}

/** Containers that ended by themselves and were brought back by compose, or are gone, since they were looked at. */
export const cameBack = (before: Container[], now: Container[]): string[] =>
  before.flatMap((b) => {
    const n = now.find((c) => c.name === b.name);
    if (!n) return [`${b.name} is gone`];
    return n.restarts !== b.restarts || n.startedAt !== b.startedAt ? [`${b.name} crashed and came back: ${b.restarts} restarts, started ${b.startedAt}; now ${n.restarts}, ${n.startedAt}`] : [];
  });
