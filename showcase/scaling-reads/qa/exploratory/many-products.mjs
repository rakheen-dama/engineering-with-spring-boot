import { cacheInUse, queries, redis, sql, until } from "./lib.mjs";
import { call, ONE } from "./race.mjs";

// On a freshly started app this passes. After a long freeze of Redis it doesn't (QA.md, B1; after-a-freeze.mjs).
//
// Many products expire together (a Redis that came back empty) and 500 people want them. One rebuild each is fine; but
// are the pages stored, or does the burst itself make the app believe that Redis is away? `lost` counts that.
const ids = sql("SELECT product_id FROM product_summaries WHERE product_id BETWEEN 100 AND 1099").split("\n").map(Number);
const lost = async () => Number(/^thistlewick_cache_lost_total\S* (\S+)/m.exec(await (await fetch("http://localhost:31150/actuator/prometheus")).text())[1]);
const stats = () => redis("INFO", "stats").match(/total_commands_processed:(\d+)/)[1];
let bad = 0, rounds = 0, stuck = 0; const wrong = [];
const inUse = () => cacheInUse().then(() => true);
for (const [products, people] of Array.from({ length: Number(process.argv[2] ?? 2) }, () => [[50, 500], [100, 500], [250, 500], [250, 500], [500, 500], [250, 250], [100, 100]]).flat()) {
  redis("FLUSHALL");
  const some = ids.slice(0, products), round = () => Promise.all(Array.from({ length: people }, (_, i) => call("GET", `${ONE}/api/products/${some[i % products]}`).then((a) => { if (a.status === 200 && a.json.product.id !== some[i % products]) wrong.push({ asked: some[i % products], got: a.json.product.id, ...a.json.served, at: new Date().toISOString() }); return a; })));
  const from = (as) => JSON.stringify(as.reduce((all, a) => { const k = a.json?.served?.from ?? a.json?.code ?? a.status; all[k] = (all[k] ?? 0) + 1; return all; }, {}));
  const q0 = queries(), l0 = await lost();
  const first = await round(), q1 = queries(), l1 = await lost();
  const second = await round(), q2 = queries();
  const t = performance.now();
  const back = await until("the cache is in use", async () => (await call("GET", `${ONE}/api/system/health`)).json?.services?.cache === "UP", 15_000).catch(() => false);
  if (!back) { stuck++; console.log(`STUCK: 15 s later still "cache away", Redis says ${redis("PING")}; closing the app's connection from outside`); redis("CLIENT", "KILL", "TYPE", "normal"); await inUse(); }
  console.log(`${products} products, ${people} people: +${q1 - q0} queries, ${from(first)}, slowest ${Math.round(Math.max(...first.map((a) => a.ms)))} ms, Redis "lost" ${l1 - l0} times; again: +${q2 - q1}, ${from(second)}; in use again after ${Math.round(performance.now() - t)} ms`);
  rounds++; if (l1 > l0) bad++;
}
console.log(`${bad ? "FAIL" : "ok  "} in ${bad} of ${rounds} rounds the app gave up on a Redis that was well`);
console.log(`${wrong.length ? "FAIL" : "ok  "} ${wrong.length} readers were given another product's page ${JSON.stringify(wrong.slice(0, 3))}`);
console.log(`${stuck ? "FAIL" : "ok  "} ${stuck} times the app didn't find back to a healthy Redis`);
process.exitCode = bad || wrong.length || stuck ? 1 : 0; process.exit();
