import { PROJECT } from "./env.ts";
import { command, nap } from "./stack.ts";

// stack.ts on the k3d cluster `showcase`. Every call names its context, never the current one. A service is called what
// compose calls it; here is what it is on Kubernetes.

const CONTEXT = "k3d-showcase";
export const kubectl = (...args: string[]) => command("kubectl", "--context", CONTEXT, "-n", PROJECT, ...args);

const POSTGRES = "scaling-reads-pg";
const deployment = (service: string) => (service === "redis" ? "valkey" : service);
const selector = (service: string) => (service === "postgres" ? `cnpg.io/cluster=${POSTGRES}` : `app.kubernetes.io/name=${deployment(service)}`);

export interface Pod {
  metadata: { name: string; deletionTimestamp?: string };
  spec: { nodeName?: string };
  status: {
    phase: string;
    containerStatuses?: { ready: boolean; restartCount: number; containerID?: string; state: { running?: { startedAt: string } }; lastState?: { terminated?: { reason: string } } }[];
  };
}
export const podsOf = (service: string): Pod[] => JSON.parse(kubectl("get", "pods", "-l", selector(service), "-o", "json")).items;
const status = (pod: Pod) => pod.status.containerStatuses?.[0];
const running = (pod: Pod) => status(pod)?.state.running;
const staying = (pod: Pod) => !pod.metadata.deletionTimestamp;

function until(what: string, seconds: number, there: () => boolean) {
  for (const end = Date.now() + seconds * 1000; !there(); nap(200)) if (Date.now() > end) throw new Error(`k3d: ${what}: not within ${seconds} s`);
}

/** What containerd on the pod's node does to its process. */
const task = (pod: Pod, what: string, ...signal: string[]) => onNode(pod.spec.nodeName!, status(pod)!.containerID!, what, ...signal);
const onNode = (node: string, id: string, what: string, ...signal: string[]) =>
  command("docker", "exec", node, "ctr", "-n", "k8s.io", "task", what, ...signal, id.replace("containerd://", ""));

/**
 * What `docker pause` does, for every pod of a service. The cache stays frozen for as long as one likes: its probes are commands
 * in its container, which can't start while it is paused, and the kubelet doesn't count that as a failure. Postgres, for 20 s at
 * most: its probes are requests to the instance manager, which is frozen with it, and after three misses Kubernetes kills it
 * (tried with 90 s: killed after 37, serving again after 40).
 */
const frozen = new Map<string, { node: string; id: string }[]>();
export function freeze(service: string) {
  const now = podsOf(service).filter((p) => running(p) && staying(p));
  if (!now.length) throw new Error(`k3d: no pod of ${service} runs`);
  pause(service, now);
}
/** Each container is written down once it is paused, and crossed out once it goes on: whatever fails, thaw() knows what is left. */
function pause(service: string, pods: Pod[]) {
  const paused: { node: string; id: string }[] = [];
  frozen.set(service, paused);
  for (const pod of pods) {
    task(pod, "pause");
    paused.push({ node: pod.spec.nodeName!, id: status(pod)!.containerID! });
  }
}
export function thaw(service: string) {
  const left = frozen.get(service) ?? [], failures: unknown[] = [];
  for (const one of [...left]) {
    const crossOut = () => left.splice(left.indexOf(one), 1);
    try {
      try {
        onNode(one.node, one.id, "resume");
      } catch (e) {
        if (podsOf(service).some((p) => status(p)?.containerID === one.id)) throw e;
        crossOut();
        throw new Error(`k3d: ${service} was frozen for so long that Kubernetes restarted it: what comes next would prove nothing`);
      }
      crossOut();
    } catch (e) {
      failures.push(e);                // the others all the same
    }
  }
  if (failures.length) throw failures[0];
}

const fence = (on: boolean) =>
  kubectl("annotate", "--overwrite", `cluster.postgresql.cnpg.io/${POSTGRES}`, on ? 'cnpg.io/fencedInstances=["*"]' : "cnpg.io/fencedInstances-");
const postgresAnswers = () => {
  try {
    return inside("postgres", "psql", "-U", "postgres", "-XAtc", "SELECT 1").trim() === "1";
  } catch {
    return false;
  }
};
const stopping = (pod: Pod) => kubectl("get", "events", "--field-selector", `involvedObject.name=${pod.metadata.name},reason=Killing`, "-o", "name").trim() !== "";
const scale = (service: string, copies: number) => kubectl("scale", `deployment/${deployment(service)}`, `--replicas=${copies}`);

/**
 * SIGKILL to every pod of a service, and it stays down until start(), as `docker kill` does. Deleting a pod by force isn't that: the
 * kubelet still ends the container with SIGTERM. So its process is killed through containerd on its node. Before that the pod is told
 * to go, or the kubelet would start the container again at once. That sends SIGTERM, so the process is frozen first: it never
 * gets to act on it. Postgres belongs to its operator, which would bring it back: it is fenced while it is frozen, so its container
 * starts again without a server in it.
 */
export function kill(service: string) {
  const now = podsOf(service).filter(running);
  if (!now.length) throw new Error(`k3d: no pod of ${service} runs`);
  try {
    pause(service, now);
    if (service === "postgres") fence(true);
    else {
      // Not before the kubelet itself has begun to stop the pod, which it says in an event. A deletion timestamp isn't enough: on a
      // busy machine the kubelet saw the dead container first, started it again, and the new one took half a minute to stop.
      scale(service, 0);
      until(`the kubelet stops ${service}`, 20, () => now.every((p) => stopping(p)));
    }
    for (const pod of now) {
      task(pod, "kill", "-s", "SIGKILL");
      frozen.get(service)!.shift();    // in the order they were paused
    }
  } catch (e) {
    try { thaw(service); } catch { /* the first failure says more */ }
    throw e;
  }
  if (service !== "postgres") until(`${service} is gone`, 60, () => podsOf(service).length === 0);
}
/** One pod's process only. Kubernetes starts it again by itself, which is what somebody who runs two pods relies on. */
export const killPod = (pod: Pod) => void task(pod, "kill", "-s", "SIGKILL");

/**
 * SIGTERM, with time for its own shutdown. Postgres: CloudNativePG shuts the server down and leaves the pod (fencing). That takes
 * 0.4 s, but up to 25 s when the last fence was lifted less than 30 s ago: leave a pause between two runs of J8.
 */
export function stop(service: string) {
  if (service === "postgres") {
    fence(true);
    return until("Postgres is fenced", 60, () => !postgresAnswers());
  }
  scale(service, 0);
  until(`${service} is gone`, 60, () => podsOf(service).length === 0);
}

/** Returns once its container runs, as `docker start` does; it isn't ready yet. */
export function start(service: string) {
  if (service === "postgres") return void fence(false);
  // What is wanted, not what runs: a pod on its way out may still run.
  if (kubectl("get", `deployment/${deployment(service)}`, "-o", "jsonpath={.spec.replicas}").trim() === "0") scale(service, 1);
  until(`${service} runs`, 60, () => podsOf(service).some((p) => running(p) && staying(p)));
}

/** Answers like a container with a healthcheck that passes. */
export function healthy(service: string) {
  const pods = podsOf(service).filter(staying);
  return pods.length > 0 && pods.every((p) => status(p)?.ready) && (service !== "postgres" || postgresAnswers());
}

/** Who the pods of a service are, and since when: another pod, a start or a restart changes it. */
export const since = (service: string) => podsOf(service).filter(staying)
  .map((p) => `${p.metadata.name} ${running(p)?.startedAt} ${status(p)?.restartCount} ${status(p)?.lastState?.terminated?.reason === "OOMKilled"}`).sort().join(", ");
export const restarts = (service: string) => podsOf(service).reduce((sum, p) => sum + (status(p)?.restartCount ?? 0), 0);

/** The arguments of kubectl that run a command in the service's container. */
export function exec(service: string, ...args: string[]): string[] {
  const pod = podsOf(service).find((p) => running(p) && staying(p));
  if (!pod) throw new Error(`k3d: no pod of ${service} runs`);
  return ["--context", CONTEXT, "-n", PROJECT, "exec", "-i", pod.metadata.name, "-c", service === "redis" ? "valkey" : service, "--", ...args];
}
const inside = (service: string, ...args: string[]) => command("kubectl", ...exec(service, ...args));

/** The log of every pod of a service, those on their way out too. */
export function logs(service: string, seconds: number) {
  const pods = podsOf(service);
  if (!pods.length) throw new Error(`k3d: there is no pod of ${service}`);
  return pods.map((p) => kubectl("logs", p.metadata.name, `--since=${seconds}s`, "--tail=-1")).join("\n");
}

/** What every pod of the app answers on its management port, which only the cluster reaches: through the API server. A pod that doesn't run answers nothing. */
export const management = (path: string) => podsOf("app").filter(staying).map((p) => {
  try {
    return kubectl("get", "--raw", `/api/v1/namespaces/${PROJECT}/pods/${p.metadata.name}:8081/proxy${path}`);
  } catch {
    return null; // an answer that isn't 2xx, or none
  }
});
