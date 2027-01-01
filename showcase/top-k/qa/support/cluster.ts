import { execFile, execFileSync } from "node:child_process";

// Dueslip on the k3d cluster `showcase` (../../deploy), as far as the journeys and scripts that run there need it: the shards, as their
// administrator, the pods, and the generated secrets. Every call names its context, never the current one. Nothing here stops or kills
// anything: that is tried on compose only.

const NAMESPACE = "showcase-top-k";
const kubectl = ["--context", "k3d-showcase", "-n", NAMESPACE];

/** kubectl, without holding up the browsers. What it says when it fails, and never the command. */
export function kube(args: string[], { input, seconds = 30 }: { input?: string; seconds?: number } = {}): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = execFile("kubectl", [...kubectl, ...args], { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`kubectl ${args[0]}: ${stderr.trim().slice(-500) || `ended with ${error.code ?? error.signal} and said nothing`}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

/** Runs a command in Postgres' pod, whichever the cluster's read-write Service points at. */
export const inPostgres = (command: string[], input: string, seconds = 30) => kube(["exec", "-i", "service/top-k-pg-rw", "-c", "postgres", "--", ...command], { input, seconds });

export interface Pod {
  service: string;
  status: string;
  ready: boolean;
  restarts: number;
  startedAt: string;
}
/** What compose calls them: the names that the journeys know. */
const COMPOSE_NAMES: Record<string, string> = { postgresql: "postgres", valkey: "redis" };

/** The pods that are meant to run: none that has done its work (CloudNativePG's first one), and none on its way out. */
export function podsIn(list: { items: any[] }): Pod[] {
  return list.items.filter((p) => p.status.phase !== "Succeeded" && !p.metadata.deletionTimestamp).map((p) => {
    const name = p.metadata.labels?.["app.kubernetes.io/name"] ?? p.metadata.name;
    const main = p.status.containerStatuses?.[0];
    return {
      service: COMPOSE_NAMES[name] ?? name,
      status: main?.state?.running ? "running" : (main?.state?.waiting?.reason ?? main?.state?.terminated?.reason ?? p.status.phase),
      ready: main?.ready ?? false,
      restarts: main?.restartCount ?? 0,
      startedAt: main?.state?.running?.startedAt ?? "",
    };
  });
}
export const pods = async () => podsIn(JSON.parse(await kube(["get", "pods", "-o", "json"])));

/** What a service wrote since a moment. */
export const podLog = (service: string, since: Date) =>
  execFileSync("kubectl", [...kubectl, "logs", "-l", `app.kubernetes.io/name=${service}`, "-c", service, "--tail=-1", `--since-time=${since.toISOString()}`], { encoding: "utf8", maxBuffer: 1 << 28, stdio: ["ignore", "pipe", "pipe"], timeout: 60_000 });

/** Every key of the Secrets that the top-k-data chart made, by the name it has in .env on compose. Used, and never printed. */
export function clusterSecrets(): Record<string, string> {
  const found: Record<string, string> = {};
  const { items } = JSON.parse(execFileSync("kubectl", [...kubectl, "get", "secrets", "-l", "app.kubernetes.io/part-of=top-k", "-o", "json"], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], timeout: 30_000 }));
  for (const { metadata, data } of items) {
    const role = /^dueslip-db-(.+)$/.exec(metadata.name)?.[1];
    for (const [key, value] of Object.entries(data as Record<string, string>)) {
      if (role && key !== "password") continue;
      found[role ? `${role.toUpperCase()}_DB_PASSWORD` : key] = Buffer.from(value, "base64").toString("utf8");
    }
  }
  return found;
}
