import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { container, docker, pause, redis, sql, until, ask, cacheInUse } from "./lib.mjs";
import { call, ONE, race } from "./race.mjs";

// One instance: does anybody see an older page after a confirmed change? node exploratory/staleness.mjs [part …]

const APP = "showcase-scaling-reads-app-1";
const ready = () => until("the app answers", async () => (await ask("GET", "/api/system/health")).json.status === "UP", 90_000);
const parts = {
  async rates() {
    await race({ label: "20 writers, no pause", products: 2, writers: 10, readers: 20, writePause: 0, readPause: 0, seconds: 12 });
    await race({ label: "many products", products: 40, writers: 1, readers: 3, writePause: 30, readPause: 3, seconds: 12 });
  },
  async crowd() {                                  // enough readers at once for the replies to shift (QA.md, B1)
    await cacheInUse();
    await race({ label: "300 readers, 100 products, 100 writers", products: 100, writers: 1, readers: 3, writePause: 400, readPause: 0, seconds: 15 });
  },
  async freeze() {
    for (const s of [0.15, 0.3, 1, 3, 10, 75, 90]) {
      await cacheInUse();
      await race({ label: `Redis frozen ${s} s`, products: 5, readers: 4, writePause: 150, readPause: 20, during: async () => {
        await pause(1_500); container("pause", "redis");
        try { await pause(s * 1000); } finally { container("unpause", "redis"); }
        await pause(6_000);
      } });
    }
  },
  async flood() {                                  // marks are tried even while Redis is frozen: where do the unsent ones go?
    await cacheInUse();
    await race({ label: "Redis frozen 25 s under 60 writers without a pause", products: 30, writers: 2, readers: 2, writePause: 0, readPause: 20, during: async () => {
      await pause(1_000); container("pause", "redis");
      try { await pause(25_000); } finally { container("unpause", "redis"); }
      const back = Date.now(); await cacheInUse(); console.log(`     the cache in use again ${Date.now() - back} ms after the thaw`); await pause(4_000);
    } });
  },
  async slow() {                                   // answers, but late; and answers readers, but not writers
    for (const [how, ms] of [["ALL", 120], ["ALL", 250], ["WRITE", 250], ["WRITE", 8_000]]) {
      await cacheInUse();
      await race({ label: `CLIENT PAUSE ${ms} ${how}, again and again`, products: 5, readers: 4, writePause: 60, readPause: 10, during: async () => {
        for (let i = 0; i < (ms > 1000 ? 2 : 12); i++) { redis("CLIENT", "PAUSE", String(ms), how); await pause(ms + Math.random() * 400); }
        await pause(3_000);
      } });
    }
  },
  async kills() {
    await cacheInUse();
    await race({ label: "Redis killed and started 10 times", products: 5, readers: 4, writePause: 60, readPause: 10, during: async () => {
      for (let i = 0; i < 10; i++) {
        await pause(300 + Math.random() * 1_700); container("kill", "redis");
        await pause(Math.random() * 1_200); container("start", "redis");
      }
      await pause(5_000);
    } });
  },
  async full() {                                   // strangers fill Redis to its limit, pages and marks are evicted
    await cacheInUse();
    const evicted = () => Number(/evicted_keys:(\d+)/.exec(redis("INFO", "stats"))[1]);
    const before = evicted();
    await race({ label: "Redis full", products: 10, readers: 4, writePause: 60, readPause: 10, during: async () => {
      const end = Date.now() + 20_000;
      for (let i = 0; Date.now() < end; i++) {
        await promisify(execFile)("docker", ["exec", "showcase-scaling-reads-redis-1", "redis-cli", "EVAL", "for i=1,300 do redis.call('SET', 'filler:'..ARGV[1]..':'..i, string.rep('x', 20000), 'EX', 120) end", "0", String(i)]);
      }
    } });
    console.log(`     ${evicted() - before} keys evicted, ${/used_memory_human:(\S+)/.exec(redis("INFO", "memory"))[1]} in use`);
    redis("FLUSHALL");
  },
  async deaths() {
    for (let i = 0; i < 8; i++) {
      await ready(); await cacheInUse();
      await race({ label: `the app killed (${i + 1})`, products: 12, writers: 2, readers: 2, writePause: 10, readPause: 5, during: async () => {
        await pause(700 + Math.random() * 600); container("kill", "app");
        const left = sql("SELECT count(*) FROM pending_refreshes");
        container("start", "app");
        await ready();
        console.log(`     ${left} notes left by the dead process`);
        await pause(1_500);
      } });
    }
  },
  async notes() {                                  // a long outage in which every product changes
    await cacheInUse();
    const ids = sql("SELECT product_id FROM product_summaries ORDER BY 1 LIMIT 2000").split("\n").map(Number);
    const versions = new Map();
    const all = async (what) => { let i = 0; await Promise.all(Array.from({ length: 60 }, async () => { while (i < ids.length) await what(ids[i++]); })); };
    await all((id) => call("GET", `${ONE}/api/products/${id}`));
    container("pause", "redis");
    let refused = 0, slowest = 0;
    const began = Date.now();
    try {
      await all(async (id) => { const a = await call("PUT", `${ONE}/api/products/${id}/price`, { price: 7.77 }); slowest = Math.max(slowest, a.ms); a.status === 200 ? versions.set(id, a.json.version) : refused++; });
    } finally { container("unpause", "redis"); }
    const open = sql("SELECT count(*) FROM pending_refreshes"), back = Date.now();
    let older = 0, read = 0;
    const reading = all(async (id) => { const a = await call("GET", `${ONE}/api/products/${id}`); if (a.status === 200) { read++; if (a.json.product.version < (versions.get(id) ?? 0)) older++; } });
    await until("the cache is in use", async () => (await ask("GET", "/api/system/health")).json.services.cache === "UP", 60_000);
    const inUse = Date.now() - back;
    await reading;
    await until("no note is left", () => sql("SELECT count(*) FROM pending_refreshes") === "0");
    console.log(`${older ? "FAIL" : "ok  "} ${versions.size} prices changed with Redis frozen in ${Date.now() - began} ms (refused ${refused}, slowest ${Math.round(slowest)} ms): ${open} notes; the cache in use again after ${inUse} ms, no note left after ${Date.now() - back} ms; ${read} reads meanwhile, ${older} older`);
    if (older) process.exitCode = 1;
  },
};
const asked = process.argv.slice(2);
for (const part of asked.length ? asked : Object.keys(parts)) { console.log(`== ${part} ${new Date().toISOString()}`); await parts[part](); }
console.log(`the app: ${docker("inspect", "-f", "restarts {{.RestartCount}}, oom {{.State.OOMKilled}}", APP)}`);
process.exit();
