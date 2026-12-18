import { cacheInUse, docker, queries, redis, sql, until } from "./lib.mjs";
import { call, ONE } from "./race.mjs";

// Everything is cached, nobody writes, Redis is well. N people open different products in the same moment. Expected: N
// pages from the cache, no query, and everybody gets the product they asked for.   node exploratory/cached-crowd.mjs [rounds] [people,people…]
// A freshly started app passes. To see it fail: exploratory/after-a-freeze.mjs
const rounds = Number(process.argv[2] ?? 12);
const ids = sql("SELECT product_id FROM product_summaries WHERE product_id BETWEEN 100 AND 299").split("\n").map(Number);
const errors = async () => { const all = {}; for (const m of (await (await fetch("http://localhost:31150/actuator/prometheus")).text()).matchAll(/^lettuce_seconds_count\{db_operation="(\w+)".*?error="(\w+)".*?\} (\S+)/gm)) if (m[2] !== "none") all[`${m[1]} ${m[2]}`] = Number(m[3]); return all; };
const minus = (a, b) => JSON.stringify(Object.fromEntries(Object.entries(a).map(([k, v]) => [k, v - (b[k] ?? 0)]).filter(([, v]) => v)));
const direct = () => [...docker("logs", "--since", "5m", "showcase-scaling-reads-app-1").matchAll(/OutOfDirectMemoryError/g)].length;
const wrong = [], lines = [];
let stuck = 0, gaveUp = 0, failed = 0, cold = 0;
for (const people of (process.argv[3] ?? "50,100,200,300,400,500").split(",").map(Number)) {
  const told = {}; let left = 0, q = 0; const e0 = await errors();
  for (let r = 0; r < rounds; r++) {
    const back = await until("in use", async () => (await call("GET", `${ONE}/api/system/health`)).json?.services?.cache === "UP", 10_000).catch(() => false);
    if (!back) { stuck++; redis("CLIENT", "KILL", "TYPE", "normal"); await cacheInUse(); }
    const warm = [];
    for (let i = 0; i < ids.length; i += 20) warm.push(...await Promise.all(ids.slice(i, i + 20).map((id) => call("GET", `${ONE}/api/products/${id}`))));     // all cached, gently
    cold += warm.filter((a) => a.status !== 200).length;
    const before = queries();
    const answers = await Promise.all(Array.from({ length: people }, async (_, i) => { const id = ids[(i * 7 + r) % ids.length], a = await call("GET", `${ONE}/api/products/${id}`); if (a.status === 200 && a.json.product.id !== id) wrong.push({ asked: id, got: a.json.product.id, from: a.json.served.from, at: new Date().toISOString() }); return a; }));
    failed += answers.filter((a) => a.status !== 200).length;
    const more = queries() - before; q += more; if (more > people * 0.05) left++;                        // a page may expire in between
    for (const a of answers) { const k = a.json?.served?.from ?? a.json?.code ?? a.status; told[k] = (told[k] ?? 0) + 1; }
  }
  gaveUp += left;
  console.log(`${people} people, ${rounds} times: ${JSON.stringify(told)}, +${q} queries in ${left} rounds; the client's failures ${minus(await errors(), e0)}`);
}
console.log(`${gaveUp ? "FAIL" : "ok  "} ${gaveUp} rounds in which cached pages cost queries`);
console.log(`${stuck ? "FAIL" : "ok  "} ${stuck} times the app didn't find back to a healthy Redis within 10 s`);
console.log(`${wrong.length ? "FAIL" : "ok  "} ${wrong.length} readers were given another product's page ${JSON.stringify(wrong.slice(0, 4))}`);
console.log(`${failed ? "FAIL" : "ok  "} ${failed} of the crowd got no page`);
console.log(`${cold ? "FAIL" : "ok  "} ${cold} pages couldn't be cached beforehand`);
console.log(`     OutOfDirectMemoryError in the log: ${direct()}`);
process.exitCode = gaveUp || stuck || wrong.length || failed || cold ? 1 : 0; process.exit();
