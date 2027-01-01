// k3d only: a crowd on a product nobody has cached, what it cost, and why: timeouts at the cache, collector, compiler, and the CPU time
// of the cache client's one thread. visitors: at most 300, past the Gateway; gateway: as many as you like. UNTRACED=1: no traces.
//   node exploratory/k3d-crowds.mjs <started|a word of yours> <people> [rounds] [gateway]     started: each on a pod that has just started
import { GATEWAY, ask, nap, kc, product, queries, valkey } from "./k3d-truth.mjs"; import http from "node:http";
export const pods = () => JSON.parse(kc("get", "pods", "-l", "app.kubernetes.io/name=app", "-o", "json")).items.filter((p) => !p.metadata.deletionTimestamp);
// Every pod's metrics, added up by name and labels; of the longest times (_max) the longest.
export function prom() { const all = {}; for (const p of pods()) { const t = kc("get", "--raw", `/api/v1/namespaces/showcase-scaling-reads/pods/${p.metadata.name}:8081/proxy/actuator/prometheus`); for (const l of t.split("\n")) { if (!l || l[0] === "#") continue; const i = l.lastIndexOf(" "), name = l.slice(0, i), v = Number(l.slice(i + 1)); all[name] = /_max(\{|$)/.test(name) ? Math.max(all[name] ?? 0, v) : (all[name] ?? 0) + v; } } return all; }
// CPU time and time spent waiting for a CPU, of every thread of the (first) pod's JVM, by group, in ms
import { execFileSync } from "node:child_process";
export function threads() { const g = {}; try { const id = pods()[0].status.containerStatuses[0].containerID.replace("containerd://", "");
  const o = execFileSync("docker", ["exec", "k3d-showcase-server-0", "sh", "-c", `P=$(crictl inspect ${id} | grep '"pid":' | grep -o '[0-9]*' | sort -n | tail -1); cd /proc/$P/task; for t in *; do echo "$(cat $t/comm)|$(cat $t/schedstat)"; done 2>/dev/null`], { encoding: "utf8" });
  for (const l of o.split("\n").filter(Boolean)) { const [n, v] = l.split("|"), [c, w] = v.split(" ").map(Number); if (!(w >= 0) || /^C[12] /.test(n)) continue; const k = /lettuce-nio/.test(n) ? "lettuce" : /^ForkJoin/.test(n) ? "carriers" : /^(GC|G1|VM)/.test(n) ? "gc" : "rest"; g[k] ??= [0, 0]; g[k][0] += c / 1e6; g[k][1] += w / 1e6; } } catch {} return g; }
const sum = (m, re) => Object.entries(m).filter(([k]) => re.test(k)).reduce((s, [, v]) => s + v, 0);
const big = new http.Agent({ maxSockets: Infinity });
export async function crowd(id, n, via, label) {
  const th = threads(), t0 = new Date(), before = { p: prom(), q: queries(), c: valkey("INFO", "commandstats") }, warned = Date.now();
  valkey("SLOWLOG", "RESET"); let told = {}, took; const b = performance.now();
  if (via === "gateway") { const r = await Promise.all(Array.from({ length: n }, () => ask(GATEWAY, "GET", `/api/products/${id}`, undefined, { agent: big, timeout: 15_000 }))); for (const x of r) { const k = x.json?.served ? x.json.served.from + (x.json.served.redisAway ? " (away)" : "") : x.json?.code ?? `${x.status} ${x.raw ?? ""}`; told[k] = (told[k] ?? 0) + 1; } took = Math.max(...r.map((x) => x.a - x.b)); }
  else { const s = await ask(GATEWAY, "POST", "/api/demo-visitors/runs", { scenario: "at-once", productId: id, visitors: n }); if (s.status !== 201) throw new Error(JSON.stringify(s)); let run; do { await nap(50); run = (await ask(GATEWAY, "GET", `/api/demo-visitors/runs/${s.json.id}`)).json; } while (!run.done); told = Object.fromEntries(Object.entries(run.told).filter(([, v]) => v)); took = performance.now() - b; if (Object.keys(run.errors).length) told.errors = run.errors; }
  await nap(1200); const th2 = threads(); const a = { p: prom(), q: queries() }; const slow = valkey("SLOWLOG", "LEN");
  const ps = pods(); const log = ps.map((p) => kc("logs", p.metadata.name, `--since-time=${new Date(+t0 - 500).toISOString()}`)).join("\n").split("\n").filter((l) => /Redis is away|mixed up/.test(l)).map((l) => JSON.parse(l)).map((l) => `+${new Date(l["@timestamp"]) - t0} ms ${l.message.replace(/: pages come.*/, "")}`);
  const d = (re) => +(sum(a.p, re) - sum(before.p, re)).toFixed(4);
  const row = { label, at: t0.toISOString(), pods: ps.length, age: Math.round((t0 - new Date(ps[0].status.containerStatuses[0].state.running.startedAt)) / 1000), n, via: via ?? "visitors", queries: a.q - before.q, told, lost: d(/^thistlewick_cache_lost/), ms: Math.round(took), log,
    hmgetMax: Math.round(1000 * Math.max(...Object.entries(a.p).filter(([k]) => /^lettuce_seconds_max.*HMGET/.test(k)).map(([, v]) => v))), lettuceErrors: d(/^lettuce_seconds_count.*error="(?!none)/), gcMs: Math.round(1000 * d(/^jvm_gc_pause_seconds_sum/)), gcs: d(/^jvm_gc_pause_seconds_count/), cpuS: +(d(/^process_cpu_time_ns/) / 1e9).toFixed(2), compiledMs: d(/^jvm_compilation_time/), fullGcMs: Math.round(1000 * d(/^jvm_gc_pause_seconds_sum.*major/)), fullGcs: d(/^jvm_gc_pause_seconds_count.*major/), oldGenMb: Math.round(sum(before.p, /^jvm_memory_used_bytes.*G1 Old Gen/) / 1048576), refused: d(/^api_requests_refused/), valkeySlow: slow, threadsCpuAndWaitMs: Object.fromEntries(Object.entries(th2).map(([k, [c, w]]) => [k, [Math.round(c - (th[k]?.[0] ?? 0)), Math.round(w - (th[k]?.[1] ?? 0))]])) };
  console.log(`${row.queries <= 1 ? "1 query " : "MORE    "} ${JSON.stringify(row)}`); return row;
}
export const up = async () => { for (const end = Date.now() + 90_000; Date.now() < end; await nap(50)) { const r = await ask(GATEWAY, "GET", "/api/system/health", undefined, { timeout: 2000 }); if (r.status === 200 && r.json?.services?.cache === "UP") return performance.now(); } throw new Error("not up"); };
export async function fresh() { const old = pods().map((p) => p.metadata.name); kc("delete", "pod", ...old, "--wait=true"); await up(); }
if (process.argv[1]?.endsWith("k3d-crowds.mjs")) {
  const [, , what, n, rounds = "1", via] = process.argv;
  const ids = []; for (let i = 0; i < rounds * 1; i++) ids.push(await product(GATEWAY, "crowd"));
  for (const id of ids) { if (what === "started") await fresh(); await crowd(id, Number(n), via, what); await nap(1500); }
  process.exit();
}
