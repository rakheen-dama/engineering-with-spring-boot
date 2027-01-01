import { execFile } from "node:child_process";

// Benchreel on the k3d cluster `showcase` (../../deploy), as far as the journeys that run there need it: its pods from inside, their logs,
// and which ways lead to them. Every call names its context, never the current one. Nothing here stops or kills anything: that is tried
// on compose only.

const NAMESPACE = "showcase-youtube";
const WHERE = ["--context", "k3d-showcase", "-n", NAMESPACE];

/** kubectl, without holding up the browsers. Never shows more than two of its arguments in an error: they may hold addresses. */
export function kubectl(args: string[], { input, seconds = 30 }: { input?: string; seconds?: number } = {}): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = execFile("kubectl", [...WHERE, ...args], { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`kubectl ${args.slice(0, 2).join(" ")}: ${stderr.trim().slice(-500) || error.code}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

// Where compose's services are here: what to name, and which of the pod's containers.
const PLACES: Record<string, [pod: string, container: string]> = {
  postgres: ["service/youtube-pg-rw", "postgres"],
  redis: ["deployment/valkey", "valkey"],
  temporal: ["deployment/temporal-admintools", "admin-tools"], // the command line tools; the server is four other pods
  "storage-events": ["deployment/rustfs", "storage-events"], // beside storage, in its pod
};
const place = (service: string) => PLACES[service] ?? [`deployment/${service}`, service];

/** A command in the container that stands for a service of compose's. */
export const inside = (service: string, command: string[], input?: string) => {
  const [pod, container] = place(service);
  return kubectl(["exec", "-i", pod, "-c", container, "--", ...command], { input });
};
/** What it has written. Only its newest file, up to 10 MB: more than a run of the journeys writes. */
export const logs = (service: string) => {
  const [pod, container] = place(service);
  return kubectl(["logs", pod, "-c", container]);
};

/** What has to be there and ready. Temporal is four servers here; its jobs and storage's are gone when they are done. */
const WORKLOADS = ["gateway", "video-service", "processing-service", "edge", "rustfs", "valkey", "youtube-pg", "temporal-pg",
  ...["frontend", "history", "matching", "worker", "admintools"].map((part) => `temporal-${part}`)];
export async function notReady(): Promise<string[]> {
  const ready = JSON.parse(await kubectl(["get", "pods", "-o", "json"])).items
    .filter(({ metadata, status }: any) => !metadata.deletionTimestamp && status.conditions?.some((c: any) => c.type === "Ready" && c.status === "True"))
    .map(({ metadata: { labels = {} } }: any) => labels["cnpg.io/cluster"] ?? (labels["app.kubernetes.io/name"] === "temporal" ? `temporal-${labels["app.kubernetes.io/component"]}` : labels["app.kubernetes.io/name"]));
  return WORKLOADS.filter((w) => !ready.includes(w));
}

/** The pod's address and its Service's. */
export async function addresses(service: string): Promise<string[]> {
  const pods = await kubectl(["get", "pods", "-l", `app.kubernetes.io/name=${service}`, "-o", "jsonpath={.items[*].status.podIP}"]);
  const own = await kubectl(["get", "service", service, "-o", "jsonpath={.spec.clusterIP}"]);
  return [...pods.trim().split(/\s+/), own.trim()].filter(Boolean);
}

/** Every way from outside the cluster to a service, which are compose's published ports: routes through the Gateway, and ports of a node or a load balancer. */
export async function waysIn(service: string): Promise<string[]> {
  const list = async (kind: string) => JSON.parse(await kubectl(["get", kind, "-o", "json"])).items as any[];
  const [routes, services, pods] = await Promise.all([list("httproutes.gateway.networking.k8s.io"), list("services"), list("pods")]);
  const its = pods.filter((p) => p.metadata.labels?.["app.kubernetes.io/name"] === service);
  const selects = (s: any) => s.spec.selector && its.some((p) => Object.entries(s.spec.selector).every(([k, v]) => p.metadata.labels[k] === v));
  const names = services.filter(selects).map((s) => s.metadata.name);
  return [
    ...routes.flatMap((r) => r.spec.rules.flatMap((rule: any) => (rule.backendRefs ?? []).filter((b: any) => names.includes(b.name)).map((b: any) => `${r.spec.hostnames.join(", ")} -> ${b.name}:${b.port}`))),
    ...services.filter((s) => selects(s) && s.spec.type !== "ClusterIP").map((s) => `${s.spec.type} ${s.metadata.name}`),
    ...its.flatMap((p) => p.spec.containers.flatMap((c: any) => (c.ports ?? []).filter((port: any) => port.hostPort).map((port: any) => `port ${port.hostPort} of the node`))),
  ];
}

/** A service's metrics. No pod may read them but the gateway's; the API server, on the node, may. */
export async function metrics(service: string): Promise<string> {
  const pod = (await kubectl(["get", "pods", "-l", `app.kubernetes.io/name=${service}`, "--field-selector=status.phase=Running", "-o", "jsonpath={.items[0].metadata.name}"])).trim();
  return kubectl(["get", "--raw", `/api/v1/namespaces/${NAMESPACE}/pods/${pod}:8081/proxy/actuator/prometheus`]);
}

/** The status of a GET, from processing-service's own pod: that is where ffmpeg runs. Its image has no curl, but bash can open connections. */
export async function statusForFfmpeg(address: string): Promise<number> {
  const { hostname, port, pathname, search } = new URL(address);
  const answer = await inside("processing-service", ["timeout", "5", "bash", "-c",
    'exec 3<>"/dev/tcp/$1/$2" && printf "GET %s HTTP/1.1\\r\\nHost: %s\\r\\nConnection: close\\r\\n\\r\\n" "$3" "$1:$2" >&3 && head -n 1 <&3', "bash", hostname, port || "80", pathname + search]);
  return Number(/^HTTP\/1\.1 (\d{3})/.exec(answer)?.[1]);
}
