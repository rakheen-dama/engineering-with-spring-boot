import { execFile, spawn } from "node:child_process";
import { promisify } from "node:util";
import { K3D } from "./lib.mjs";
import { killPod, kubectl, podsOf } from "../support/cluster.ts";

// What the two k3d checks share: how many pods of the app there are, and a way to each of them.
if (!K3D) throw new Error("on k3d only: QA_ENV=k3d");
export { killPod, kubectl, podsOf };

/** Without holding up the readers and writers of this process, as support/ would. */
export const meanwhile = async (name, ...args) => (await promisify(execFile)(name, args, { maxBuffer: 64 << 20, timeout: 180_000 })).stdout;
export const kube = (...args) => meanwhile("kubectl", "--context", "k3d-showcase", "-n", "showcase-scaling-reads", ...args);
export const podsNow = async (name) => JSON.parse(await kube("get", "pods", "-l", `app.kubernetes.io/name=${name}`, "-o", "json")).items;

export function appPods(copies) {
  kubectl("scale", "deployment/app", `--replicas=${copies}`);
  rolledOut();
  return podsOf("app").filter((p) => !p.metadata.deletionTimestamp);
}
export const rolledOut = () => kubectl("rollout", "status", "deployment/app", "--timeout=55s");

/** An address on this machine for each pod itself, past the Service and the Gateway. */
export const addresses = (pods) => Promise.all(pods.map((pod) => new Promise((ok, no) => {
  const child = spawn("kubectl", ["--context", "k3d-showcase", "-n", "showcase-scaling-reads", "port-forward", `pod/${pod.metadata.name}`, ":8080"]);
  process.on("exit", () => child.kill());
  child.stdout.on("data", (d) => { const m = /127.0.0.1:(\d+)/.exec(d); if (m) ok(`http://127.0.0.1:${m[1]}`); });
  child.on("exit", () => no(new Error(`the port-forward to ${pod.metadata.name} ended`)));
})));
