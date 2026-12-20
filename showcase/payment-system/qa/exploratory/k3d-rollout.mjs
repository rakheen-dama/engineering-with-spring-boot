// k3d only: a deployment nobody notices? Two pods of each of Copperbell's services, customers paying all along, and every
// service restarted by `kubectl rollout restart`, one after the other. Every call that didn't go through is counted.
//   QA_ENV=k3d RATE=10 node exploratory/k3d-rollout.mjs
import { execFileSync } from "node:child_process";
import { audit, check, finish, healthy, settled, sleep } from "./lib.mjs";
import { Load } from "./load.mjs";

const SERVICES = ["gateway", "payment-service", "card-vault", "reconciliation-service", "webhook-service"];
const kubectl = (...args) => execFileSync("kubectl", ["--context", "k3d-showcase", "-n", "showcase-payment-system", ...args], { encoding: "utf8" });
const rolledOut = (s) => kubectl("rollout", "status", `deployment/${s}`, "--timeout=180s");
const scale = (n) => { for (const s of SERVICES) kubectl("scale", `deployment/${s}`, `--replicas=${n}`); SERVICES.forEach(rolledOut); };

scale(2);
try {
  await healthy();
  const load = await new Load(Number(process.env.RATE ?? 10)).start();
  await sleep(5000);
  for (const s of SERVICES) {
    kubectl("rollout", "restart", `deployment/${s}`);
    // Asynchronously: execFileSync would stop this process, and with it the customers.
    const { execFile } = await import("node:child_process");
    await new Promise((ok, no) => execFile("kubectl", ["--context", "k3d-showcase", "-n", "showcase-payment-system", "rollout", "status", `deployment/${s}`, "--timeout=180s"], (e) => e ? no(e) : ok()));
    await sleep(8000);                                             // the old pods end after the new ones are ready
    console.log(`t=${load.at()} s: ${s} restarted`);
  }
  await load.finish();
  const lost = load.calls.filter((c) => c.answer !== "ok"), looks = load.looks.filter((l) => !l.answer.startsWith("200") && l.answer !== "all UP");
  check(lost.length === 0, `merchants' calls that didn't go through, of ${load.calls.length}`, String(lost.length));
  check(looks.length === 0, `the dashboard's, of ${load.looks.length}`, String(looks.length));
  await settled(120);
  audit("after the rollouts");
} finally {
  scale(1);                                                        // whatever happened above
}
finish();
