// k3d only: two pods of each of Copperbell's own services, as production runs them. Customers pay all along while one pod
// of a pair is killed (SIGKILL; Kubernetes starts it again), then the next pair's. Nothing may be charged twice or lost,
// and both pods of a pair must have worked. Afterwards each service is back to one pod.
//   QA_ENV=k3d RATE=10 node exploratory/k3d-two-pods.mjs
import { execFileSync } from "node:child_process";
import { audit, check, finish, healthy, settled, sleep } from "./lib.mjs";
import { Load } from "./load.mjs";

const SERVICES = ["gateway", "payment-service", "card-vault", "reconciliation-service", "webhook-service"];
const kubectl = (...args) => execFileSync("kubectl", ["--context", "k3d-showcase", "-n", "showcase-payment-system", ...args], { encoding: "utf8", maxBuffer: 1 << 28 });
const scale = (n) => {
  for (const s of SERVICES) kubectl("scale", `deployment/${s}`, `--replicas=${n}`);
  for (const s of SERVICES) kubectl("rollout", "status", `deployment/${s}`, "--timeout=180s");
};
const pods = (s) => kubectl("get", "pods", "-l", `app.kubernetes.io/name=${s}`, "-o", "jsonpath={range .items[*]}{.metadata.name} {.spec.nodeName} {.status.containerStatuses[0].containerID}{\"\\n\"}{end}")
  .trim().split("\n").map((l) => l.split(" ")).map(([name, node, id]) => ({ name, node, id: id.replace("containerd://", "") }));
/** Requests a pod has answered, or the rows it wrote: what its own metrics say, read through the API server. */
const metric = (pod, pattern) => kubectl("get", "--raw", `/api/v1/namespaces/showcase-payment-system/pods/${pod}:8081/proxy/actuator/prometheus`)
  .split("\n").filter((l) => pattern.test(l)).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);

scale(2);
await healthy();
const load = await new Load(Number(process.env.RATE ?? 10)).start();
await sleep(8000);
for (const s of SERVICES) {
  const [victim] = pods(s);
  execFileSync("docker", ["exec", victim.node, "ctr", "-n", "k8s.io", "task", "kill", "-s", "SIGKILL", victim.id]);
  console.log(`t=${load.at()} s: killed ${victim.name}`);
  await sleep(1000);
  kubectl("rollout", "status", `deployment/${s}`, "--timeout=180s");
  console.log(`t=${load.at()} s: two pods again`);
  await sleep(5000);
}
await load.finish();
const caught = await settled(180);
check(caught.took !== null, "everything caught up by itself", `${caught.took} s after the load ended`);
for (const s of SERVICES) {
  const work = s === "reconciliation-service" || s === "webhook-service" ? /^hikaricp_connections_usage_seconds_count/ : /^http_server_requests_seconds_count\{.*outcome="SUCCESS"/;
  const each = pods(s).map((p) => metric(p.name, work));
  check(each.length === 2 && each.every((n) => n > 0), `both pods of ${s} worked since they last started`, each);
}
audit("after two pods of everything, each killed once");
scale(1);
finish();
