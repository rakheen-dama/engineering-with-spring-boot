// k3d only: two pods of each of Copperbell's own services, as production runs them. Customers pay all along while one pod
// of a pair is killed (SIGKILL; Kubernetes starts it again), then the next pair's. Nothing may be charged twice or lost,
// every customer gets a final answer, and both pods of a pair must have worked. Afterwards each service is back to one pod.
//   QA_ENV=k3d RATE=10 node exploratory/k3d-two-pods.mjs
import { execFile, execFileSync } from "node:child_process";
import { promisify } from "node:util";
import { audit, check, finish, healthy, settled, sleep, until } from "./lib.mjs";
import { Load } from "./load.mjs";

const SERVICES = ["gateway", "payment-service", "card-vault", "reconciliation-service", "webhook-service"];
const kubectl = (...args) => execFileSync("kubectl", ["--context", "k3d-showcase", "-n", "showcase-payment-system", ...args], { encoding: "utf8", maxBuffer: 1 << 28 });
/** For while customers pay: execFileSync would stop this process, and the customers with it. */
const run = promisify(execFile);
const during = async (...args) => (await run("kubectl", ["--context", "k3d-showcase", "-n", "showcase-payment-system", ...args])).stdout;
const scale = (n) => {
  for (const s of SERVICES) kubectl("scale", `deployment/${s}`, `--replicas=${n}`);
  for (const s of SERVICES) kubectl("rollout", "status", `deployment/${s}`, "--timeout=180s");
};
const pods = async (s) => (await during("get", "pods", "-l", `app.kubernetes.io/name=${s}`, "-o", "jsonpath={range .items[*]}{.metadata.name} {.spec.nodeName} {.status.containerStatuses[0].containerID} {.status.containerStatuses[0].ready}{\"\\n\"}{end}"))
  .trim().split("\n").map((l) => l.split(" ")).map(([name, node, id, ready]) => ({ name, node, id: id.replace("containerd://", ""), ready: ready === "true" }));
/** Requests a pod has answered, or the rows it wrote: what its own metrics say, read through the API server. */
const metric = async (pod, pattern) => (await during("get", "--raw", `/api/v1/namespaces/showcase-payment-system/pods/${pod}:8081/proxy/actuator/prometheus`))
  .split("\n").filter((l) => pattern.test(l)).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);

scale(2);
try {
  await healthy();
  const load = await new Load(Number(process.env.RATE ?? 10)).start();
  await sleep(8000);
  for (const s of SERVICES) {
    const pair = await pods(s), [victim] = pair;
    const work = s === "reconciliation-service" || s === "webhook-service" ? /^hikaricp_connections_usage_seconds_count/ : /^http_server_requests_seconds_count\{.*outcome="SUCCESS"/;
    const each = await Promise.all(pair.map((p) => metric(p.name, work)));
    check(each.length === 2 && each.every((n) => n > 0), `both pods of ${s} were at work`, each);
    await run("docker", ["exec", victim.node, "ctr", "-n", "k8s.io", "task", "kill", "-s", "SIGKILL", victim.id]);
    console.log(`t=${load.at()} s: killed ${victim.name}`);
    // Not `rollout status`: it may answer before Kubernetes has noticed that the container is gone.
    const back = await until(`${victim.name} is back`, 180, async () => (await pods(s)).some((p) => p.name === victim.name && p.id !== victim.id && p.ready));
    console.log(`t=${load.at()} s: two pods again, after ${back.took} s`);
    await sleep(5000);
  }
  await load.finish();
  // A charge that the kill cut off before it reached the network ends as failed, not charged: the customer may pay again.
  // The audit below holds every "failed" and "succeeded" against the network's own records.
  const open = load.done.filter((d) => d.end !== "succeeded" && d.end !== "failed");
  check(load.done.length > 0 && open.length === 0, `every one of ${load.done.length} customers has a final answer`,
    `${load.done.filter((d) => d.end === "failed").length} of them: failed, not charged${open.length ? `; open: ${JSON.stringify(open.slice(0, 5))}` : ""}`);
  const caught = await settled(180);
  check(caught.took !== null, "everything caught up by itself", `${caught.took} s after the load ended`);
  audit("after two pods of everything, each killed once");
} finally {
  scale(1);                                                        // whatever happened above
}
finish();
