import { PROJECT } from "./env.ts";
import { command, container, SERVICES, type Container } from "./stack.ts";

// stack.ts on the k3d cluster `showcase`. Every call names its context, never the current one. A service is called what compose
// calls it; here is what it is on Kubernetes.

const CONTEXT = "k3d-showcase";
const kubectl = (args: string[], options?: { input?: string; seconds?: number }) => command("kubectl", ["--context", CONTEXT, ...args], options);
const ours = (args: string[], options?: { input?: string; seconds?: number }) => kubectl(["-n", PROJECT, ...args], options);

const POSTGRES = "strava-pg", KAFKA = "strava", BROKERS = "strava-dual-role";
const pause = (on: boolean) => `strimzi.io/pause-reconciliation${on ? "=true" : "-"}`;
const deployment = (service: string) => (service === "redis" ? "valkey" : service);
const pods = (service: string) =>
  service === "postgres" ? `cnpg.io/cluster=${POSTGRES}` : service === "kafka" ? `strimzi.io/cluster=${KAFKA},strimzi.io/component-type=kafka` : `app.kubernetes.io/name=${deployment(service)}`;

interface Pod {
  metadata: { name: string; labels?: Record<string, string>; deletionTimestamp?: string };
  spec: { nodeName?: string };
  status: { phase: string; containerStatuses?: { ready: boolean; restartCount: number; containerID?: string; state: { running?: { startedAt: string }; terminated?: { exitCode: number } } }[] };
}
const podsOf = async (selector: string, namespace = PROJECT): Promise<Pod[]> => JSON.parse(await kubectl(["-n", namespace, "get", "pods", "-l", selector, "-o", "json"])).items;
const running = (pod: Pod) => pod.status.containerStatuses?.[0]?.state.running;

export const isRunning = async (service: string) => (await podsOf(pods(service))).some((p) => running(p));

async function until(what: string, seconds: number, there: () => Promise<boolean>) {
  for (const end = Date.now() + seconds * 1000; ; await new Promise((r) => setTimeout(r, 200))) {
    if (await there()) return;
    if (Date.now() > end) throw new Error(`k3d: ${what}: not within ${seconds} s`);
  }
}

/** What Strimzi's pod set listed before kill() emptied it. If a run ends in between: without the pause the operator makes it again. */
let brokers: unknown;

/**
 * SIGKILL, and it stays down until start(), as `docker kill` does. Deleting a pod by force isn't that: the kubelet still ends the
 * container with SIGTERM. So its process is killed through containerd on its node. Before that the pod is told to go, or the kubelet
 * would start the container again at once. That sends SIGTERM, so the process is frozen first: it never gets to act on it.
 * Kafka: the operator is paused, and its pod set emptied (the pod set's controller doesn't know the pause). Postgres is fenced instead
 * (CloudNativePG): it is shut down at once, not killed.
 */
export async function kill(service: string, copy = 1) {
  if (service === "postgres") {
    await ours(["annotate", "--overwrite", `cluster.postgresql.cnpg.io/${POSTGRES}`, 'cnpg.io/fencedInstances=["*"]']);
    return until("Postgres is fenced", 60, async () => !(await postgresAnswers()));
  }
  const now = (await podsOf(pods(service))).filter(running);
  // One of several: only its process. Kubernetes starts it again by itself, which is what somebody who runs two pods relies on.
  if (now.length > 1) return task(now[copy - 1], "kill", "-s", "SIGKILL");
  for (const pod of now) await task(pod, "pause");
  if (service === "kafka") {
    await ours(["annotate", "--overwrite", `kafka.kafka.strimzi.io/${KAFKA}`, pause(true)]);
    brokers = JSON.parse(await ours(["get", `strimzipodset.core.strimzi.io/${BROKERS}`, "-o", "json"])).spec.pods;
    await listed([]);
    await until("Kafka's pod is told to go", 20, async () => (await podsOf(pods(service))).every((p) => p.metadata.deletionTimestamp));
  } else await scale(service, 0);
  for (const pod of now) await task(pod, "kill", "-s", "SIGKILL");
  await until(`${service} is gone`, 60, async () => (await podsOf(pods(service))).length === 0);
}

/** What containerd on the pod's node does to its process. If it has ended by itself meanwhile, this fails: then it wasn't killed. */
const task = (pod: Pod, what: string, ...signal: string[]) =>
  command("docker", ["exec", pod.spec.nodeName!, "ctr", "-n", "k8s.io", "task", what, ...signal, pod.status.containerStatuses![0].containerID!.replace("containerd://", "")]);

const listed = (what: unknown) => ours(["patch", `strimzipodset.core.strimzi.io/${BROKERS}`, "--type=merge", "-p", JSON.stringify({ spec: { pods: what } })]);

/** SIGTERM, with time for the services' own shutdown. */
export async function stop(service: string) {
  if (["postgres", "kafka"].includes(service)) throw new Error(`${service} is its operator's: kill() it`);
  await scale(service, 0);
  await until(`${service} is gone`, 60, async () => (await podsOf(pods(service))).length === 0);
}

/** Returns once its container runs, as `docker start` does; it isn't ready yet. */
export async function start(service: string) {
  if (service === "postgres") {
    await ours(["annotate", `cluster.postgresql.cnpg.io/${POSTGRES}`, "cnpg.io/fencedInstances-"]);
    return;
  }
  if (service === "kafka") {
    if (brokers) await listed(brokers);
    await ours(["annotate", `kafka.kafka.strimzi.io/${KAFKA}`, pause(false)]);
  } else {
    // What is wanted, not what runs: a pod on its way out may still run. Above 0, kill() has left the other copies alone.
    const wanted = await ours(["get", `deployment/${deployment(service)}`, "-o", "jsonpath={.spec.replicas}"]);
    if (wanted.trim() === "0") await scale(service, 1);
  }
  await until(`${service} runs`, 60, async () => (await podsOf(pods(service))).some((p) => running(p) && !p.metadata.deletionTimestamp));
}

const scale = (service: string, copies: number) => ours(["scale", `deployment/${deployment(service)}`, `--replicas=${copies}`]);
const postgresAnswers = () => inside("postgres", ["psql", "-U", "postgres", "-X", "-c", "SELECT 1"]).then(() => true, () => false);

/** Runs a command in the service's container. */
export async function inside(service: string, args: string[], input?: string): Promise<string> {
  const pod = (await podsOf(pods(service))).find((p) => running(p) && !p.metadata.deletionTimestamp);
  if (!pod) throw new Error(`k3d: no pod of ${service} runs`);
  return ours(["exec", "-i", pod.metadata.name, ...(service === "postgres" ? ["-c", "postgres"] : []), "--", ...args], { input: input ?? "" });
}

/** Every service's pod under the name its container has on compose, and the Job that prepared storage. A second pod of a service is `-2`. */
export async function containers(): Promise<Container[]> {
  const found = await Promise.all(SERVICES.map(async (service) => {
    const all = service === "jaeger" ? await podsOf("app.kubernetes.io/name=jaeger", "observability") : await podsOf(pods(service));
    return all.map((pod, i) => describe(container(service, i + 1), pod));
  }));
  const jobs = JSON.parse(await ours(["get", "jobs", "-l", "app.kubernetes.io/name=storage-setup", "-o", "json"])).items;
  const setup = jobs.map((job: { status: { succeeded?: number; startTime: string } }): Container =>
    ({ name: container("storage-setup"), status: job.status.succeeded ? "exited" : "running", health: "", restarts: 0, startedAt: job.status.startTime, exit: 0 }));
  return [...found.flat(), ...setup];
}

function describe(name: string, pod: Pod): Container {
  const status = pod.status.containerStatuses?.[0];
  return {
    name, status: pod.metadata.deletionTimestamp ? "stopping" : status?.state.running ? "running" : "waiting", health: status?.ready ? "healthy" : "starting",
    restarts: status?.restartCount ?? 0, startedAt: status?.state.running?.startedAt ?? "", exit: status?.state.terminated?.exitCode ?? 0,
  };
}
