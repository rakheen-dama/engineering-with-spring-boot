// Exploratory (QA 2026-12-18, k3d): buyers keep holding and paying through the Gateway while the app is disturbed.
//   node exploratory/k3d-rush-failure.mjs kill      one app pod SIGKILLed through containerd, 3 s into the rush
//   node exploratory/k3d-rush-failure.mjs rollout   kubectl rollout restart; the rush lasts until it is done
// Buyers repeat a payment they got no answer to (it is safe to repeat), never a hold. Afterwards the rows must add up:
// nothing sold twice, no half order, and every order a buyer was told is paid, is.
import { execFileSync, spawn } from "node:child_process";
import { books, call, check, done, event, hold, kube, kubectl, pay, sleep, sql, tally } from "./lib.mjs";
const how = process.argv[2];
if (!["kill", "rollout"].includes(how)) throw new Error("kill or rollout?");
const e = await event(`rush ${how}`, 50, 40, 500);
const T = Date.now().toString(36), holds = [], pays = [], told = new Set(), slow = [];
const pods = () => kubectl("get", "pods", "-l", "app.kubernetes.io/name=app", "-o", "jsonpath={range .items[*]}{.metadata.name} {.status.containerStatuses[0].restartCount} {.status.containerStatuses[0].ready}{\"; \"}{end}");
const failedAt = [], texts = new Set();
const safe = async (f) => {
  const r = await f().catch((x) => ({ status: 0, code: x.cause?.code ?? x.name }));
  if (r.status === 0 || r.status >= 500) { failedAt.push(Date.now()); texts.add((r.text ?? r.code).slice(0, 160)); }
  return r;
};
let running = true, n = 0;
async function buyer() {
  while (running) {
    const i = n++, who = `b${T}-${i}`, t = Date.now();
    const first = String.fromCharCode(65 + (i % 26)), k = 1 + Math.floor(Math.random() * 39);
    const h = await safe(() => hold(e, who, i % 4 === 0 ? { standing: 1 } : { seats: [`${first}${k}`, `${first}${k + 1}`] }));
    holds.push(h); slow.push(Date.now() - t);
    if (h.status !== 201) { await sleep(20); continue; }
    for (let tries = 0; tries < 20; tries++) {
      const p = await safe(() => pay(h.json.order.id, who));
      pays.push(p);
      if (p.status === 200) { told.add(h.json.order.id); break; }
      if (p.status >= 400 && p.status < 500) break;
      await sleep(300);
    }
    await sleep(20);
  }
}
console.log("before:", pods());
const rush = Promise.all(Array.from({ length: 60 }, buyer));
await sleep(3000);
const t0 = Date.now();
if (how === "kill") {
  const [node, id, pod] = kubectl("get", "pods", "-l", "app.kubernetes.io/name=app", "-o", "jsonpath={.items[0].spec.nodeName} {.items[0].status.containerStatuses[0].containerID} {.items[0].metadata.name}").split(" ");
  execFileSync("docker", ["exec", node, "ctr", "-n", "k8s.io", "task", "kill", "-s", "SIGKILL", id.replace("containerd://", "")]);
  console.log(`SIGKILLed ${pod} after ${holds.length} holds`);
  await sleep(15_000);
} else {
  kubectl("rollout", "restart", "deployment/app");
  await new Promise((ok) => spawn("kubectl", [...kube, "rollout", "status", "deployment/app", "--timeout=180s"], { stdio: "inherit" }).on("exit", ok));
  console.log(`rollout done after ${Math.round((Date.now() - t0) / 1000)} s`);
  await sleep(12_000);                                       // the old pods finish shutting down
}
running = false;
await rush;
console.log("after: ", pods());
console.log(`holds ${holds.length}`, tally(holds), `slowest ${Math.max(...slow)} ms`);
console.log(`pays ${pays.length}`, tally(pays));
const bad = (a) => a.filter((x) => x.status === 0 || x.status >= 500).length;
console.log(`answers lost or 5xx: ${bad(holds)} holds, ${bad(pays)} pays`);
if (failedAt.length) console.log(`from ${failedAt[0] - t0} to ${failedAt.at(-1) - t0} ms after the ${how}; they said:`, [...texts]);
if (how === "rollout") check("a rollout costs no buyer an answer", bad(holds) + bad(pays) === 0);
await books(e, how);
const paid = new Set(sql(`SELECT id FROM orders WHERE event_id=${e} AND status='paid'`).map((r) => r[0]));
check("every order a buyer was told is paid, is; and no other", told.size === paid.size && [...told].every((id) => paid.has(id)), { told: told.size, paid: paid.size });
const half = sql(`SELECT count(*) FROM orders o WHERE event_id=${e} AND (status='paid' OR status='held' AND expires_at > now())
  AND cardinality(seat_labels) <> (SELECT count(*) FROM seats WHERE order_id=o.id)`)[0][0];
check("no half order: every live or paid order has all its seats", half === "0", half);
const lost = sql(`SELECT count(*) FROM orders WHERE event_id=${e} AND status='held' AND expires_at > now()`)[0][0];
console.log(`holds that succeeded without their buyer hearing of it (they lapse by themselves): ${lost}`);
const s = (await call("GET", "/api/system/health")).json;
check("healthy afterwards", s?.status === "UP", s);
done();
