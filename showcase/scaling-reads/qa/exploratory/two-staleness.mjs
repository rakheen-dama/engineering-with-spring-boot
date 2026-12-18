import { container, docker, pause, redis, sql, until } from "./lib.mjs";
import { call, ONE, race, TWO } from "./race.mjs";

// Two instances: one writes, the other reads, and something happens to one of them. Start them with
//   exploratory/two-instances.sh up
//   docker compose -p showcase-scaling-reads -f compose.yaml -f compose.two.yaml -f qa/exploratory/compose.direct.yaml --env-file .env up -d --no-recreate … (see QA.md)
// node exploratory/two-staleness.mjs [part …]

const name = (s) => `showcase-scaling-reads-${s}-1`;
const address = (s) => docker("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", name(s));
const cache = async (base) => (await call("GET", `${base}/api/system/health`)).json?.services?.cache;
export const bothUse = () => until("both use the cache", async () => (await cache(ONE)) === "UP" && (await cache(TWO)) === "UP", 180_000);
// Redis drops everything to and from one instance, silently, as a network that is cut does. Nobody else notices.
const cut = (s) => docker("exec", "--privileged", name("redis"), "ip", "route", "add", "blackhole", address(s));
const mend = (s) => docker("exec", "--privileged", name("redis"), "ip", "route", "del", "blackhole", address(s));

const parts = {
  async rates() {
    for (const [label, writeTo, readFrom] of [["writes at 1, reads at 2", [ONE], [TWO]], ["writes at 2, reads at 1", [TWO], [ONE]], ["both do both", [ONE, TWO], [TWO, ONE]]])
      await race({ label, products: 10, writers: 3, readers: 6, writePause: 15, readPause: 2, seconds: 12, writeTo, readFrom });
  },
  async frozen() {                                 // app-2 is frozen while it rebuilds, the other one goes on
    for (const s of [1, 4, 10]) {
      await bothUse();
      await race({ label: `app-2 frozen ${s} s, 3 times`, products: 10, writers: 2, readers: 6, writePause: 20, readPause: 2, writeTo: [ONE], readFrom: [TWO, ONE], during: async () => {
        for (let i = 0; i < 3; i++) { await pause(1_000); container("pause", "app-2"); await pause(s * 1000); container("unpause", "app-2"); await pause(1_000); }
      } });
    }
  },
  async cut() {                                    // Redis out of reach for one of them
    for (const [label, writeTo, readFrom, who] of [["Redis cut off from app-2, which writes; app reads", [TWO], [ONE], "app-2"], ["Redis cut off from app-2, which reads; app writes", [ONE], [TWO], "app-2"], ["Redis cut off from app-2, both do both", [ONE, TWO], [TWO, ONE], "app-2"]]) {
      await bothUse();
      let mended;
      await race({ label: `${label}, 20 s`, products: 8, writers: 2, readers: 5, writePause: 60, readPause: 5, writeTo, readFrom, during: async () => {
        await pause(1_500); cut(who);
        try { await pause(20_000); } finally { mend(who); mended = Date.now(); }
        await pause(5_000);
      } });
      await bothUse();
      console.log(`     app-2 used the cache again ${((Date.now() - mended) / 1000).toFixed(1)} s after the network was back (or earlier)`);
    }
  },
  async stores() {
    for (const [label, act] of [
      ["Redis frozen 10 s", async () => { container("pause", "redis"); await pause(10_000); container("unpause", "redis"); }],
      ["Redis killed 5 times", async () => { for (let i = 0; i < 5; i++) { container("kill", "redis"); await pause(Math.random() * 1500); container("start", "redis"); await pause(500 + Math.random() * 1500); } }],
      ["Redis takes no writes for 8 s", async () => { redis("CLIENT", "PAUSE", "8000", "WRITE"); await pause(9_000); }],
      ["app-2 killed 3 times while it writes", async () => { for (let i = 0; i < 3; i++) { await pause(500 + Math.random() * 500); container("kill", "app-2"); container("start", "app-2"); await until("app-2", async () => (await cache(TWO)) === "UP", 60_000); } }],
    ]) {
      await bothUse();
      await race({ label: `two instances, ${label}`, products: 8, writers: 2, readers: 5, writePause: 60, readPause: 5, writeTo: [ONE, TWO], readFrom: [TWO, ONE], during: async () => { await pause(1_500); await act(); await pause(4_000); } });
    }
  },
  // app-2 is frozen between asking Postgres and storing, for longer than a mark lives. Meanwhile the other one confirms a
  // newer price. Then nobody writes any more: does app-2's old page come back?
  async asleep() {
    for (const [how, freeze, thaw] of [["frozen", () => container("pause", "app-2"), () => container("unpause", "app-2")], ["cut off from Redis", () => cut("app-2"), () => mend("app-2")]]) {
      await bothUse();
      const ids = sql("SELECT product_id FROM product_summaries WHERE product_id BETWEEN 1000 AND 1999").split("\n").map(Number);
      redis("FLUSHALL");
      let stop = false, i = 0;
      const readers = Array.from({ length: 60 }, async () => { while (!stop) await Promise.race([call("GET", `${TWO}/api/products/${ids[i++ % ids.length]}`), until("", () => stop, 90_000).catch(() => 0)]); });
      await pause(250); freeze(); stop = true;
      const asked = i, confirmed = new Map();
      const some = ids.slice(Math.max(0, asked - 90), asked);
      for (const id of some) { const a = await call("PUT", `${ONE}/api/products/${id}/price`, { price: 5.55 }); if (a.json?.showsEverywhere) confirmed.set(id, a.json.version); }
      console.log(`     ${asked} asked for, ${confirmed.size} prices changed and confirmed everywhere; now nobody asks until their marks have expired`);
      const left = () => Number(redis("EVAL", "local n = 0 for _, id in ipairs(ARGV) do for c = 1, 8 do n = n + redis.call('EXISTS', 'product:' .. id .. ':' .. c) end end return n", "0", ...[...confirmed.keys()].map(String)));
      const began = Date.now();
      await until("the marks have expired", () => left() === 0, 90_000);
      const slept = Math.round((Date.now() - began) / 1000);
      thaw();
      const back = performance.now(), old = new Map(); let reads = 0, last = 0, sample, quiet = 0;
      const since = () => (performance.now() - back) / 1000;
      // until app-2 is well again and nobody has seen an old page for 5 s
      while (quiet < 5 && since() < 150) {
        let now = 0;
        await Promise.all([...confirmed].map(async ([id, v]) => { const a = await call("GET", `${ONE}/api/products/${id}`); reads++; if (a.status === 200 && a.json.product.version < v) { now++; old.set(id, 1); last = since(); sample ??= { product: id, saw: a.json.product.version, price: a.json.product.price, confirmed: v, ...a.json.served, atS: +since().toFixed(1) }; } }));
        quiet = now || (await cache(TWO)) !== "UP" ? 0 : quiet + 1;
        await pause(1_000);
      }
      await Promise.all(readers);
      console.log(`${old.size ? "FAIL" : "ok  "} app-2 ${how} for ${slept} s while it rebuilt: ${old.size} of ${confirmed.size} products showed the old page at the OTHER instance, the last ${last.toFixed(0)} s after; ${reads} reads, app-2 well after ${since().toFixed(0)} s${sample ? `; e.g. ${JSON.stringify(sample)}` : ""}`);
      if (old.size) process.exitCode = 1;
    }
  },
};
const asked = process.argv.slice(2);
for (const part of asked.length ? asked : Object.keys(parts)) { console.log(`== ${part} ${new Date().toISOString()}`); await parts[part](); }
process.exit();
