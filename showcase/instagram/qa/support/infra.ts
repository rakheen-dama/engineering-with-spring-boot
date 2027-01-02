import { execFile } from "node:child_process";
import { PROJECT } from "./env.ts";

// What only the outside can see and do, through docker.

export const container = (service: string, copy = 1) => `${PROJECT}-${service}-${copy}`;
export const REDIS = ["redis-1", "redis-2", "redis-3"];

interface How {
  input?: string;
  seconds?: number;
}
/** docker, without holding up the browsers. */
export async function docker(args: string[], how: How = {}): Promise<string> {
  return run("docker", args, how);
}
/** A command inside a service's container. */
export const exec = (service: string, command: string[], how: How = {}) =>
  docker(["exec", "-i", container(service), ...command], how);

function run(program: string, args: string[], { input, seconds = 30 }: How): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = execFile(program, args, { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`${program} ${args.slice(0, 2).join(" ")}: ${stderr.trim().slice(-500) || error.message.split("\n")[0]}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

export const isRunning = async (service: string, copy = 1) => (await docker(["inspect", "-f", "{{.State.Running}}", container(service, copy)])).trim() === "true";
/** SIGKILL: no graceful shutdown. Compose doesn't start it again. */
export async function kill(service: string, copy = 1) {
  await docker(["kill", container(service, copy)]);
  const exit = (await docker(["inspect", "-f", "{{.State.ExitCode}}", container(service, copy)])).trim();
  if (exit !== "137") throw new Error(`setup: ${service} was killed, but ended with ${exit} and not 137`);
}
/** SIGTERM first, and the time compose gives it to end by itself. */
export const stop = async (service: string, copy = 1) => void (await docker(["stop", container(service, copy)], { seconds: 60 }));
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
export const SERVICES = ["gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service",
  "dynamodb", "sqs", ...REDIS, "rustfs", "storage-events", "edge", "temporal", "jaeger"];
/** They do their work once and end. */
export const SETUP = ["storage-setup"];
const LOOK = "{{.Name}}\t{{.State.Status}}\t{{if .State.Health}}{{.State.Health.Status}}{{end}}\t{{.RestartCount}}\t{{.State.StartedAt}}\t{{.State.ExitCode}}";

export async function look(names: string[]): Promise<Container[]> {
  return (await docker(["inspect", "-f", LOOK, ...names])).split("\n").filter(Boolean).map((line) => {
    const [name, status, health, restarts, startedAt, exit] = line.split("\t");
    return { name: name.replace(/^\//, ""), status, health, restarts: Number(restarts), startedAt, exit: Number(exit) };
  });
}
/** The project's containers. An image that compose has built carries the project's label, and so does whatever else was made from it: only compose numbers its containers. */
export async function containers(): Promise<Container[]> {
  const names = (await docker(["ps", "-a", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--filter", "label=com.docker.compose.container-number", "--format", "{{.Names}}"])).split("\n").filter(Boolean);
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

/** Containers that ended by themselves and were brought back by compose, or are gone, since they were looked at. Not the setup jobs: `up` makes them anew, and unwell() says whether they ended well. */
export const cameBack = (before: Container[], now: Container[]): string[] =>
  before.filter((b) => !SETUP.some((s) => b.name === container(s))).flatMap((b) => {
    const n = now.find((c) => c.name === b.name);
    if (!n) return [`${b.name} is gone`];
    return n.restarts !== b.restarts || n.startedAt !== b.startedAt ? [`${b.name} crashed and came back: ${b.restarts} restarts, started ${b.startedAt}; now ${n.restarts}, ${n.startedAt}`] : [];
  });
