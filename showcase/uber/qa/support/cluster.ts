import { execFileSync } from "node:child_process";
import type { Container } from "./infra.ts";

// Kerbline on the k3d cluster `showcase` (../../deploy), as far as the journeys that run there need it: how its pods stand, and the
// database and the caches from inside. Every call names its context, never the current one. Nothing here stops or kills anything: that is
// tried on compose only.

const WHERE = ["--context", "k3d-showcase", "-n", "showcase-uber"];
export const kubectl = (...args: string[]) => [...WHERE, ...args];

/** kubectl's arguments to run something in the pod that stands for a service of compose's. */
export function inside(service: string, command: string[]): string[] {
  const cache = /^redis-(\d)$/.exec(service)?.[1];
  const [pod, name] = service === "postgres" ? ["service/uber-pg-rw", "postgres"] : cache ? [`deployment/valkey-${cache}`, "valkey"] : [`deployment/${service}`, service];
  return kubectl("exec", "-i", pod, "-c", name, "--", ...command);
}

/** What has to be there. The stores have compose's names; Temporal is four servers here, and its two setup jobs are gone when they are done. */
export const WORKLOADS = ["gateway", "ride-service", "location-service", "matching-service", "city", "postgres", "kafka", "topic-operator", "redis-1", "redis-2", "redis-3",
  ...["frontend", "history", "matching", "worker", "web", "admintools"].map((part) => `temporal-${part}`)];

/** Which of them a pod is; undefined for one that isn't Kerbline's, or is a job. */
export function workload(labels: Record<string, string>): string | undefined {
  const [name, part] = [labels["app.kubernetes.io/name"], labels["app.kubernetes.io/component"]];
  const found = labels["cnpg.io/cluster"] ? "postgres"
    : labels["strimzi.io/component-type"] ? (labels["strimzi.io/component-type"] === "kafka" ? "kafka" : "topic-operator")
    : name === "valkey" ? labels["app.kubernetes.io/instance"].replace("valkey", "redis")
    : name === "temporal" ? `temporal-${part}` : name;
  return WORKLOADS.find((w) => w === found);
}

/** `kubectl get pods -o json` in the words of compose: a pod that isn't ready is unhealthy, one that is on its way out doesn't count. */
export function asContainers(pods: string): Container[] {
  return JSON.parse(pods).items.flatMap(({ metadata, status }: any) => {
    const name = workload(metadata.labels ?? {});
    if (!name || metadata.deletionTimestamp) return [];
    const ready = status.conditions?.some((c: any) => c.type === "Ready" && c.status === "True");
    const [one] = status.containerStatuses ?? [];
    const running = one?.state.running;
    return [{ name, status: running ? "running" : (one?.state.waiting?.reason ?? one?.state.terminated?.reason ?? status.phase), health: ready ? "healthy" : "unhealthy",
      restarts: one?.restartCount ?? 0, startedAt: running?.startedAt ?? "", exit: one?.state.terminated?.exitCode ?? 0 }];
  });
}

/** location-service's password for the caches, as the uber-data chart made it. Used, never printed. */
export const cachePassword = () =>
  Buffer.from(execFileSync("kubectl", kubectl("get", "secret", "kerbline-cache", "-o", "jsonpath={.data.LOCATION_REDIS_PASSWORD}"), { encoding: "utf8", timeout: 30_000 }), "base64").toString("utf8");
