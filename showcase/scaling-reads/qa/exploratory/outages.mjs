import { ask, container, containers, docker, K3D, newProduct, pause, queries, redis, report, sql, until } from "./lib.mjs";
import { call, ONE, race } from "./race.mjs";

// What things cost, and what people are told when Postgres is killed, frozen or slow, and when both stores are away.
//   node exploratory/outages.mjs [part …]

const up = () => until("all is well", async () => { const h = (await ask("GET", "/api/system/health")).json; return h.status === "UP" && h.services.cache === "UP"; }, 90_000);
const count = (answers) => answers.reduce((all, a) => { const k = `${a.status} ${a.json?.code ?? a.json?.served?.from ?? ""}`.trim(); all[k] = (all[k] ?? 0) + 1; return all; }, {});
const slowest = (answers) => Math.round(Math.max(...answers.map((a) => a.ms)));
const read = (id) => call("GET", `${ONE}/api/products/${id}`);
const process1 = () => containers.startedAt("app");
const before = process1();
const ids = sql("SELECT product_id FROM product_summaries WHERE product_id BETWEEN 100 AND 399").split("\n").map(Number);
const honest = (answers) => answers.every((a) => a.status === 200 || (a.status === 503 && ["busy", "database-unavailable"].includes(a.json?.code)));

const parts = {
  async cost() {
    await up(); redis("FLUSHALL");
    let q = queries();
    const many = await Promise.all(ids.slice(0, 250).flatMap((id) => [read(id), read(id)]));
    report([["500 at once over 250 products, nothing cached", honest(many) && queries() - q <= 252, `+${queries() - q} queries, ${JSON.stringify(count(many))}, slowest ${slowest(many)} ms`]]);
    // Whoever was told "busy" has cached nothing: those products get their page first, gently.
    for (let i = 0; i < 250; i += 20) await Promise.all(ids.slice(i, Math.min(i + 20, 250)).map(read));
    q = queries();
    const again = await Promise.all(ids.slice(0, 250).flatMap((id) => [read(id), read(id)]));
    report([["  the same again", again.every((a) => a.json?.served?.from === "cache" || a.status === 503) && queries() === q, `+${queries() - q} queries, ${JSON.stringify(count(again))}`]]);
    // made-up numbers without end, beside rebuilds and cached pages
    let stop = false, made = 0; const told = {};
    const strangers = Array.from({ length: 300 }, async (_, i) => { for (let n = 0; !stop; n++) { const a = await read(800_000_000 + i * 100_000 + n); made++; const k = `${a.status} ${a.json?.code ?? ""}`; told[k] = (told[k] ?? 0) + 1; } });
    await pause(500);
    const cached = [], rebuilt = [], writes = [];
    for (let i = 0; i < 40; i++) {
      cached.push(await read(ids[i]));
      redis("DEL", ...Array.from({ length: 8 }, (_, c) => `product:${ids[100 + i]}:${c + 1}`)); rebuilt.push(await read(ids[100 + i]));
      writes.push(await call("PUT", `${ONE}/api/products/${ids[200 + i]}/reviews/cost`, { rating: 3, comment: "" }));
    }
    stop = true; await Promise.all(strangers);
    report([[`${made} made-up numbers by 300 strangers: cached pages go on`, cached.every((a) => a.status === 200), `slowest ${slowest(cached)} ms; a rebuild ${JSON.stringify(count(rebuilt))}, slowest ${slowest(rebuilt)} ms; a review ${JSON.stringify(count(writes))}, slowest ${slowest(writes)} ms; strangers ${JSON.stringify(told)}`],
      ["  nothing about them is in Redis", redis("--scan", "--pattern", "product:8000*") === "", ""]]);
  },
  async killed() {
    for (const [what, away, back] of [["killed", () => container("kill", "postgres"), () => container("start", "postgres")], ["frozen", () => container("pause", "postgres"), () => container("unpause", "postgres")]]) {
      await up();
      const r = await race({ label: `Postgres ${what} for 12 s`, products: 6, writers: 2, readers: 5, writePause: 40, readPause: 10, during: async () => { await pause(1_500); away(); await pause(12_000); back(); await up(); await pause(2_000); } });
      report([["  nothing but the page, busy or database-unavailable", [...Object.keys(r.reads), ...Object.keys(r.writes)].every((k) => /^(200|everywhere|in a few s|503 (busy|database-unavailable))$/.test(k)), "see above"],
        ["  nobody waited longer than promised: a page 5 s, a change 4 s", r.slowestRead <= 5_000 && r.slowestWrite <= 4_200, `${Math.round(r.slowestRead)} ms, ${Math.round(r.slowestWrite)} ms`]]);
    }
  },
  async slow() {                                   // on compose only
    await up(); docker("update", "--cpus", "0.03", "showcase-scaling-reads-postgres-1");
    try { await race({ label: "Postgres with 3% of a CPU for 15 s", products: 20, writers: 2, readers: 8, writePause: 40, readPause: 5, seconds: 15, settle: 100, during: async () => { await pause(15_000); docker("update", "--cpus", "8", "showcase-scaling-reads-postgres-1"); await up(); await pause(1_000); } }); }
    finally { docker("update", "--cpus", "8", "showcase-scaling-reads-postgres-1"); }
  },
  async both() {
    await up(); const p = await newProduct("both"); await read(p);
    container("pause", "redis"); container("kill", "postgres");
    const answers = await Promise.all(Array.from({ length: 1_000 }, (_, i) => read(i % 2 ? p : ids[i % 250])));
    const list = await call("GET", `${ONE}/api/products?category=pots`), review = await call("PUT", `${ONE}/api/products/${p}/reviews/both`, { rating: 3, comment: "" }), h = await call("GET", `${ONE}/api/system/health`);
    report([["both away, 1,000 visitors at once: an honest refusal", honest(answers), `${JSON.stringify(count(answers))}, slowest ${slowest(answers)} ms`],
      ["  a list, a review, the health", list.status === 503 && review.status === 503 && h.status === 200, `${list.status} ${list.json.code} ${Math.round(list.ms)} ms, ${review.status} ${review.json.code} ${Math.round(review.ms)} ms, ${JSON.stringify(h.json)} ${Math.round(h.ms)} ms`]]);
    container("unpause", "redis");
    await pause(3_000);
    const only = await read(p);
    console.log(`     Redis is back, Postgres isn't: ${only.status} ${only.json?.code ?? only.json?.served?.from} (README: not read until Postgres is back)`);
    container("start", "postgres"); const t = Date.now(); await up();
    report([["  both back: all is well by itself", (await read(p)).status === 200, `${Date.now() - t} ms after Postgres was started`]]);
  },
  async crowd() {
    await up(); const p = await newProduct("crowd"); await read(p);
    container("pause", "postgres");
    let a, b;
    try { b = Promise.all(Array.from({ length: 600 }, (_, i) => read(700_000 + i))); await pause(300); a = await Promise.all(Array.from({ length: 1_000 }, () => read(p))); b = await b; } finally { container("unpause", "postgres"); }
    report([["Postgres frozen, 600 people wait for pages that aren't cached, 1,000 ask for one that is", a.every((x) => x.status === 200 || x.json?.code === "busy"), `the 1,000: ${JSON.stringify(count(a))}, slowest ${slowest(a)} ms; the 600: ${JSON.stringify(count(b))}, slowest ${slowest(b)} ms`]]);
    await up();
  },
};
const asked = process.argv.slice(2);
for (const part of asked.length ? asked : Object.keys(parts).filter((p) => !K3D || p !== "slow")) { console.log(`== ${part} ${new Date().toISOString()}`); await parts[part](); }
report([["the app is the same process", process1() === before, process1()]]);
process.exit();
