import { container, docker, newProduct, pause, queries, redis, sql, until } from "./lib.mjs";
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

/** Pages that app-2 had rebuilt and that Redis refused: too late, or older than what it knows. */
const outdated = async () => Number(/^thistlewick_pages_outdated_total\S* (\S+)/m.exec(await (await fetch("http://localhost:31152/actuator/prometheus")).text())[1]);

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
      const outdatedBefore = await outdated();
      let stop = false, i = 0;
      const readers = Array.from({ length: 60 }, async () => { while (!stop) await Promise.race([call("GET", `${TWO}/api/products/${ids[i++ % ids.length]}`), until("", () => stop, 90_000).catch(() => 0)]); });
      await pause(250); freeze(); stop = true;
      const asked = i, confirmed = new Map(), old = new Map();
      let slept = 0, reads = 0, last = 0, sample, refused = 0, since = () => 0;
      try {
        // The products of the newest 90 questions, in the readers' own way around the list.
        const some = new Set(Array.from({ length: Math.min(90, asked) }, (_, k) => ids[(asked - 1 - k) % ids.length]));
        for (const id of some) { const a = await call("PUT", `${ONE}/api/products/${id}/price`, { price: 5.55 }); if (a.json?.showsEverywhere) confirmed.set(id, a.json.version); }
        console.log(`     ${asked} asked for, ${confirmed.size} prices changed and confirmed everywhere; now nobody asks until their marks have expired`);
        const left = () => Number(redis("EVAL", "local n = 0 for _, id in ipairs(ARGV) do for c = 1, 8 do n = n + redis.call('EXISTS', 'product:' .. id .. ':' .. c) end end return n", "0", ...[...confirmed.keys()].map(String)));
        const began = Date.now();
        if (confirmed.size) await until("the marks have expired", () => left() === 0, 90_000);
        slept = Math.round((Date.now() - began) / 1000);
      } finally {
        thaw();
      }
      const back = performance.now(); let quiet = 0;
      since = () => (performance.now() - back) / 1000;
      // until app-2 is well again and nobody has seen an old page for 5 s
      while (quiet < 5 && since() < 150) {
        let now = 0;
        await Promise.all([...confirmed].map(async ([id, v]) => { const a = await call("GET", `${ONE}/api/products/${id}`); if (a.status === 200) reads++; if (a.status === 200 && a.json.product.version < v) { now++; old.set(id, 1); last = since(); sample ??= { product: id, saw: a.json.product.version, price: a.json.product.price, confirmed: v, ...a.json.served, atS: +since().toFixed(1) }; } }));
        quiet = now || (await cache(TWO)) !== "UP" ? 0 : quiet + 1;
        await pause(1_000);
      }
      await Promise.all(readers);
      refused = (await outdated()) - outdatedBefore;
      const shown = confirmed.size > 0 && reads > 0;
      console.log(`${old.size || !shown ? "FAIL" : "ok  "} app-2 ${how} for ${slept} s while it rebuilt: ${old.size} of ${confirmed.size} products showed the old page at the OTHER instance, the last ${last.toFixed(0)} s after; ${refused} pages app-2 tried to store late were refused; ${reads} reads, app-2 well after ${since().toFixed(0)} s${sample ? `; e.g. ${JSON.stringify(sample)}` : ""}`);
      if (old.size || !shown) process.exitCode = 1;
    }
  },
  // The same, but app-2 is caught at the very point that matters. Postgres is frozen first, so app-2's questions lie there
  // unanswered; then app-2 is frozen and Postgres goes on: the old pages wait in app-2's socket until it wakes up. "asleep"
  // seldom gets there: on waking, some command to Redis that was under way has timed out, and the gate is closed.
  async caught() {
    await bothUse();
    const refusedBefore = await outdated(), ids = [];
    for (let i = 0; i < 14; i++) ids.push(await newProduct("caught"));
    const others = sql("SELECT product_id FROM product_summaries WHERE product_id BETWEEN 1200 AND 1399").split("\n").map(Number);
    redis("FLUSHALL");
    await Promise.all(others.map((id) => call("GET", `${TWO}/api/products/${id}`)));     // its connections are in use until now
    const before = queries();
    let sleeps = false, marksGone = false, confirmed = new Map(), answers;
    container("pause", "postgres");
    try {
      answers = ids.map((id) => call("GET", `${TWO}/api/products/${id}`));
      await until("app-2 has its turns", () => Number(redis("EXISTS", ...ids.map((id) => `product:${id}:rebuild`))) >= 10, 1_500).catch(() => 0);
      container("pause", "app-2"); sleeps = true;
    } finally { container("unpause", "postgres"); }
    try {
      await until("Postgres has answered app-2", () => queries() > before, 10_000).catch(() => 0);
      const waiting = queries() - before;
      for (const id of ids) { const a = await call("PUT", `${ONE}/api/products/${id}/price`, { price: 5.55 }); if (a.json?.showsEverywhere) confirmed.set(id, a.json.version); }
      console.log(`     ${waiting} old pages wait in app-2's socket; ${confirmed.size} prices changed and confirmed everywhere`);
      marksGone = await until("the marks have expired", () => redis("--scan", "--pattern", "product:*") === "", 90_000).then(() => true);
    } finally { if (sleeps) container("unpause", "app-2"); }
    await pause(2_000);                                   // it stores now, or tries to
    let old = 0, reads = 0;
    for (const id of ids) { const a = await call("GET", `${ONE}/api/products/${id}`); if (a.status === 200) reads++; if (a.status === 200 && a.json.product.version < (confirmed.get(id) ?? 0)) old++; }
    await Promise.all(answers);
    const refused = (await outdated()) - refusedBefore, shown = marksGone && reads > 0 && old + refused > 0;
    console.log(`${!old && shown ? "ok  " : "FAIL"} app-2 asleep with old pages in its hands until their marks had expired: ${refused} refused by Redis as too late, ${old} of ${reads} products showed the old page at the OTHER instance${shown ? "" : "; app-2 NEVER GOT TO STORE, so this shows nothing"}`);
    if (old || !shown) process.exitCode = 1;
  },
};
const asked = process.argv.slice(2);
for (const part of asked.length ? asked : Object.keys(parts)) { console.log(`== ${part} ${new Date().toISOString()}`); await parts[part](); }
process.exit();
