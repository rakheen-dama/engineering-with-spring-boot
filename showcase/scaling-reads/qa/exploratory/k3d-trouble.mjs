// k3d only: trouble under reads and changes, judged by k3d-truth.mjs (independent QA, 2027-01-01).   node exploratory/k3d-trouble.mjs <part> [pods=1]
//   two | rollout | kill-app | kill-valkey | kill-postgres | pod-delete | oom | flush | rotate-db | rotate-cache
// It leaves the number of pods as it was asked for. A command that fails ends the script: what comes after it would show nothing.
import { start, GATEWAY, podWays, nap, kc, ask, psql, valkey } from "./k3d-truth.mjs"; import { execFile } from "node:child_process"; import { promisify } from "node:util"; import { fileURLToPath } from "node:url";
const run = async (n, ...a) => (await promisify(execFile)(n, a, { maxBuffer: 1 << 28, timeout: 240_000 })).stdout.trim();
const fails = (p) => p.then(() => { throw new Error("this command was meant to be killed, and wasn't"); }, (e) => String(e.stderr || e).trim());
const k = (...a) => run("kubectl", "--context", "k3d-showcase", "-n", "showcase-scaling-reads", ...a);
const chart = fileURLToPath(new URL("../../deploy/helm/scaling-reads", import.meta.url));
const helm = (...a) => run("helm", "--kube-context", "k3d-showcase", "-n", "showcase-scaling-reads", ...a);
const list = async (sel) => JSON.parse(await k("get", "pods", "-l", sel, "-o", "json")).items;
const SEL = { app: "app.kubernetes.io/name=app", valkey: "app.kubernetes.io/name=valkey", postgres: "cnpg.io/cluster=scaling-reads-pg", visitors: "app.kubernetes.io/name=visitors" };
const sigkill = async (pod) => { const id = pod.status.containerStatuses[0].containerID.replace("containerd://", ""); return run("docker", "exec", "k3d-showcase-server-0", "ctr", "-n", "k8s.io", "task", "kill", "-s", "SIGKILL", id); };
const ends = async (w) => (await list(SEL[w])).map((p) => { const c = p.status.containerStatuses?.[0]; return `${p.metadata.name} restarts ${c?.restartCount} last ${c?.lastState?.terminated ? `${c.lastState.terminated.reason} ${c.lastState.terminated.exitCode}` : "-"}`; }).join("; ");
const until = async (what, f, s = 120) => { const b = performance.now(); for (; performance.now() - b < s * 1000; await nap(100)) { try { if (await f()) return Math.round(performance.now() - b); } catch {} } console.log(`NOT within ${s} s: ${what}`); process.exitCode = 1; return -1; };
const health = async () => (await ask(GATEWAY, "GET", "/api/system/health", undefined, { timeout: 2000 })).json;
const part = process.argv[2], n = Number(process.argv[3] ?? 1);
await k("scale", "deployment/app", `--replicas=${n}`); await k("rollout", "status", "deployment/app", "--timeout=90s"); await until("one cache in use", async () => (await health()).services.cache === "UP");
await until("no pod is leaving", async () => (await list(SEL.app)).length === n);
// ways follow the pods: refreshed every 300 ms; only ready pods are asked directly
let direct = await podWays(); let stopWays = false;
const follow = (async () => { while (!stopWays) { await nap(300); try { const r = (await list(SEL.app)).filter((p) => p.status.containerStatuses?.[0]?.ready && !p.metadata.deletionTimestamp).map((p) => p.metadata.name); const base = direct[0]?.base ?? "x"; direct = r.map((name) => ({ name, pod: name, base: `http://127.0.0.1:31977/api/v1/namespaces/showcase-scaling-reads/pods/${name}:8080/proxy` })); } catch {} } })();
const ways = () => [GATEWAY, ...direct], stamp = () => new Date().toISOString().slice(11, 23);
async function under(label, what, o = {}) {
  const t = await start({ label, products: 6, writers: 2, readers: 5, ways, writeWays: ways, ...o });
  await nap(2500); const b = performance.now(), from = t.events.length; await what(t); await nap(o.after ?? 3000);
  const gate = t.events.filter((e) => e.way === "gateway"); const bad = gate.filter((e) => e.said !== "200" && !/busy|database-unavailable/.test(e.said));
  const v = await t.stop();
  if (bad.length) console.log(`     through the Gateway not the app's answer: ${bad.length} of ${gate.length} reads, from ${Math.round(bad[0].b - b)} to ${Math.round(bad.at(-1).a - b)} ms after the trouble began; ${JSON.stringify(Object.entries(Object.groupBy(bad, (e) => e.said)).map(([s, l]) => [s, l.length]))}`);
  else console.log(`     through the Gateway every answer was the app's: ${gate.length} reads`);
  const okGate = gate.filter((e) => e.said === "200").sort((a, b) => a.b - b.b); let gap = 0; for (let i = 1; i < okGate.length; i++) gap = Math.max(gap, okGate[i].a - okGate[i - 1].a); console.log(`     longest time without a page through the Gateway: ${Math.round(gap)} ms`);
  return v;
}
const parts = {
  async two() { await under(`${n} pods, all ways`, () => nap(20_000)); },
  async rollout() {
    const done = async () => { const ms = await until("rolled out", async () => { const d = JSON.parse(await k("get", "deployment/app", "-o", "json")); return d.status.observedGeneration >= d.metadata.generation && d.status.updatedReplicas === n && d.status.availableReplicas === n && d.status.replicas === n && (await list(SEL.app)).length === n; }, 180); console.log(`     took ${ms} ms until the last old pod was gone`); };
    // The number of pods through the release's own values: after `kubectl scale` Helm refuses an upgrade and a rollback (QA.md, m2).
    await helm("upgrade", "scaling-reads", chart, "--reuse-values", "--force-conflicts", "--set", `services.app.replicas=${n}`); await done();
    const rev = JSON.parse(await helm("status", "scaling-reads", "-o", "json")).version;
    await under(`rolling restart, ${n} pod(s)`, async () => { await k("rollout", "restart", "deployment/app"); await done(); });
    await under(`upgrade, ${n} pod(s)`, async () => { console.log((await helm("upgrade", "scaling-reads", chart, "--reuse-values", "--set", "cache.ttl=62s")).split("\n")[0]); await done(); });
    await under(`rollback, ${n} pod(s)`, async () => { console.log(await helm("rollback", "scaling-reads", String(rev))); await done(); });
  },
  async "kill-app"() { await under(`SIGKILL to one app pod of ${n}`, async () => { const ps = await list(SEL.app); await sigkill(ps[0]); await nap(300); console.log(`     ready again after ${await until("ready", async () => (await list(SEL.app)).every((p) => p.status.containerStatuses[0].ready && p.status.containerStatuses[0].restartCount >= 0) && (await ends("app")).includes("137"))} ms: ${await ends("app")}`); }); },
  async "kill-valkey"() { await under(`SIGKILL to the cache, ${n} app pod(s)`, async () => { await sigkill((await list(SEL.valkey))[0]); const seen = await until("the app says away", async () => (await health()).services.cache !== "UP", 10); console.log(`     noticed after ${seen} ms; in use again after ${await until("cache in use", async () => (await health()).services.cache === "UP")} ms: ${await ends("valkey")}`); }); },
  async "kill-postgres"() { await under(`SIGKILL to Postgres, ${n} app pod(s)`, async () => { await sigkill((await list(SEL.postgres))[0]); await nap(500); console.log(`     answers again after ${500 + await until("psql", async () => (await k("exec", "scaling-reads-pg-1", "-c", "postgres", "--", "psql", "-U", "postgres", "-XAtc", "SELECT 1")) === "1")} ms: ${await ends("postgres")}`); await until("database UP", async () => JSON.stringify(await health()).includes('"status":"UP"')); }, { after: 5000 }); },
  async "pod-delete"() {
    for (const [what, ...how] of [["valkey"], ["valkey", "--force", "--grace-period=0"], ["app"], ["app", "--force", "--grace-period=0"], ["postgres"], ["postgres", "--force", "--grace-period=0"]])
      await under(`kubectl delete pod ${what} ${how.join(" ")}, ${n} app pod(s)`, async () => { const p = (await list(SEL[what]))[0]; await k("delete", "pod", p.metadata.name, "--wait=false", ...how); await nap(300);
        console.log(`     all ready after ${300 + await until("ready", async () => { const l = await list(SEL[what]); return l.length === (what === "app" ? n : 1) && l.every((x) => x.metadata.uid !== p.metadata.uid && x.status.containerStatuses?.[0]?.ready); })} ms`); await until("UP", async () => { const h = await health(); return h.status === "UP" && h.services.cache === "UP"; }); });
  },
  async flush() { await under(`runbook: empty the cache, ${n} app pod(s)`, async () => { for (let i = 0; i < 5; i++) { console.log("     " + await k("exec", "deployment/valkey", "--", "sh", "-c", 'REDISCLI_AUTH="$VALKEY_PROBE_PASSWORD" valkey-cli FLUSHALL')); await nap(1500); } }); },
  async "rotate-db"() { await under(`runbook: rotate the database password, ${n} app pod(s)`, async () => { const pw = Buffer.from(`qa${Date.now()}x${Math.random().toString(36).slice(2)}`).toString("base64"); const o = await k("patch", "secret", "thistlewick-db", "-p", JSON.stringify({ data: { password: pw } })); await k("rollout", "restart", "deployment/app"); console.log(`     ${o}; ${await k("rollout", "status", "deployment/app", "--timeout=120s")}`.replace(/\n/g, " ")); }); },
  async "rotate-cache"() { await under(`runbook: rotate the cache's password, ${n} app pod(s)`, async () => { const pw = Buffer.from(`qa${Date.now()}x${Math.random().toString(36).slice(2)}`).toString("base64"); const o = await k("patch", "secret", "thistlewick-cache", "-p", JSON.stringify({ data: { REDIS_PASSWORD: pw } })); const b = performance.now(); await k("rollout", "restart", "deployment/valkey", "deployment/app"); await k("rollout", "status", "deployment/valkey", "--timeout=120s"); await k("rollout", "status", "deployment/app", "--timeout=120s"); await until("no pod is leaving", async () => (await list(SEL.app)).length === n); await until("cache in use", async () => (await health()).services.cache === "UP"); console.log(`     ${o}; the cache in use ${Math.round(performance.now() - b)} ms after the restart was asked for`); }); },
  async oom() {
    await under(`the cache out of memory, ${n} app pod(s)`, async () => { await fails(k("exec", "deployment/valkey", "--", "sh", "-c", 'REDISCLI_AUTH="$VALKEY_PROBE_PASSWORD" valkey-cli EVAL "local t={} for i=1,40 do t[i]=string.rep(tostring(i),8*1024*1024) end return #t" 0')); await nap(500); console.log(`     in use again after ${await until("cache in use", async () => (await health()).services.cache === "UP")} ms: ${await ends("valkey")}`); });
    await under(`Postgres out of memory, ${n} app pod(s)`, async () => { const o = await fails(k("exec", "scaling-reads-pg-1", "-c", "postgres", "--", "psql", "-U", "postgres", "-XAtc", "SELECT length(a.x || a.x) FROM (SELECT repeat('x', 500000000) x) a")); console.log(`     psql said: ${o.slice(0, 160).replace(/\n/g, " ")}`); await nap(500); console.log(`     answers again after ${await until("psql", async () => (await k("exec", "scaling-reads-pg-1", "-c", "postgres", "--", "psql", "-U", "postgres", "-XAtc", "SELECT 1")) === "1")} ms: ${await ends("postgres")}`); await until("UP", async () => (await health()).status === "UP"); }, { after: 5000 });
  },
};
console.log(`== ${part} ${n} ${new Date().toISOString()}`);
await parts[part](); stopWays = true; await follow; process.exit();
