// My own record of what was sent and answered, and my own judge. Everything is written down while it happens and judged afterwards.
// k3d only, for k3d-trouble.mjs and k3d-crowds.mjs (independent QA, 2027-01-01). It shares nothing with race.mjs on purpose.
//   const t = await start({ products, writers, readers, ways, rate }); ... ; const verdict = await t.stop()
// A way is { name, base, pod? }: through the Gateway, or to one pod past Service and Gateway (kubectl proxy, by the pod's name).
// Judge: a read that began at b, a change that was answered at a < b. The page must then contain it: a version at least as high, and
// what belongs to that version by my own books: the price (each change has a price nobody else ever used) and the shopper's stars.
//   "everywhere": from a on, nobody may be given less.   "in a few seconds": 3 s at other pods, 0 s at the pod that made it.
import http from "node:http"; import fs from "node:fs"; import { spawn, execFileSync } from "node:child_process";
export const NS = "showcase-scaling-reads", CTX = ["--context", "k3d-showcase", "-n", NS];
export const kc = (...a) => execFileSync("kubectl", [...CTX, ...a], { encoding: "utf8", maxBuffer: 1 << 28, stdio: ["ignore", "pipe", "pipe"] });
export const nap = (ms) => new Promise((r) => setTimeout(r, ms));
const agent = new http.Agent({ keepAlive: true, maxSockets: Infinity });
const PROXY = 31977; let proxy;
export async function podWays() {
  if (!proxy) { proxy = spawn("kubectl", ["--context", "k3d-showcase", "proxy", `--port=${PROXY}`], { stdio: "ignore" }); process.on("exit", () => proxy.kill()); await nap(700); }
  return JSON.parse(kc("get", "pods", "-l", "app.kubernetes.io/name=app", "-o", "json")).items.filter((p) => !p.metadata.deletionTimestamp)
    .map((p) => ({ name: p.metadata.name, pod: p.metadata.name, base: `http://127.0.0.1:${PROXY}/api/v1/namespaces/${NS}/pods/${p.metadata.name}:8080/proxy` }));
}
export const GATEWAY = { name: "gateway", base: "http://127.0.0.1:38080", host: "scaling-reads.localhost:38080" };
export const ask = (way, method, path, body, o = {}) => new Promise((done) => {
  const b = performance.now(); let over = false;
  const end = (status, json, raw) => { if (!over) { over = true; done({ status, json, raw, b, a: performance.now() }); } };
  const u = new URL(way.base + path), text = body === undefined ? undefined : JSON.stringify(body);
  const q = http.request(u, { method, agent: o.agent ?? agent, timeout: o.timeout ?? 20_000, headers: { ...(process.env.UNTRACED && method === "GET" ? { traceparent: `00-${[...Array(32)].map(() => "0123456789abcdef"[Math.random() * 16 | 0]).join("")}-${[...Array(16)].map(() => "123456789abcdef1"[Math.random() * 16 | 0]).join("")}-00` } : {}), ...(way.host ? { Host: way.host } : {}), ...(text ? { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(text) } : {}) } }, (r) => {
    let s = ""; r.setEncoding("utf8").on("data", (d) => (s += d)).on("error", (e) => end(0, { code: e.code })).on("end", () => { let j = null; try { j = JSON.parse(s); } catch {} end(r.statusCode, j, s.slice(0, 120)); });
  });
  q.on("timeout", () => q.destroy(Object.assign(new Error(), { code: "TIMEOUT" }))).on("error", (e) => end(0, { code: e.code ?? e.message })); q.end(text);
});
export const psql = (s) => execFileSync("kubectl", [...CTX, "exec", "scaling-reads-pg-1", "-c", "postgres", "--", "psql", "-U", "postgres", "-d", "thistlewick", "-XAtc", s], { encoding: "utf8", maxBuffer: 1 << 28 }).trim();
export const valkey = (...a) => execFileSync("kubectl", [...CTX, "exec", "deployment/valkey", "--", "sh", "-c", 'REDISCLI_AUTH="$VALKEY_PROBE_PASSWORD" valkey-cli "$@"', "sh", ...a], { encoding: "utf8", maxBuffer: 1 << 28, stdio: ["ignore", "pipe", "ignore"] }).trim();
export const queries = () => Number(psql("SELECT coalesce(sum(calls),0) FROM pg_stat_statements WHERE query LIKE '%/* product-page */%' AND query NOT LIKE '%pg_stat_statements%'"));
let serial = Date.now() % 1000;
export async function product(way = GATEWAY, label = "qa") {
  for (let i = 0; i < 50; i++) { const sku = `${label}-${Date.now().toString(36)}-${serial++}`; const r = await ask(way, "POST", "/api/products", { sku, name: sku, description: "QA", price: 1.01, category: "pots" }); if (r.status === 201) return r.json.product.id; await nap(200); }
  throw new Error("no product");
}
const who = (r) => r.status === 200 ? "200" : r.json?.code ? `${r.status} ${r.json.code}` : r.json?.kind === "Status" ? `${r.status} api-server` : r.status === 0 ? "0" : `${r.status} bare: ${String(r.raw).slice(0, 50)}`;
export async function start({ label, products = 6, writers = 2, readers = 4, writePause = 60, readPause = 12, ways, writeWays, log }) {
  const events = [], changes = new Map(), ids = []; let over = false, cent = 200 + Math.floor(Math.random() * 1000);
  for (let i = 0; i < products; i++) { const id = await product(GATEWAY, "truth"); ids.push(id); changes.set(id, []); }
  const people = [], pick = (w, i) => { const l = typeof w === "function" ? w() : w; return l[i % l.length]; };
  for (const id of ids) {
    for (let w = 0; w < writers; w++) people.push((async () => { for (let i = 0; !over; i++) {
      const way = pick(writeWays ?? ways, i + w), review = (i + w) % 3 !== 0;
      const body = review ? { rating: 1 + Math.floor(Math.random() * 5), comment: `c${serial++}` } : { price: (cent++) / 100 }, shopper = `s${w}-${i % 9}`;
      const r = await ask(way, "PUT", `/api/products/${id}/${review ? `reviews/${shopper}` : "price"}`, body);
      const ok = r.status >= 200 && r.status < 300;
      changes.get(id).push({ b: r.b, a: r.a, ok, maybe: !ok, version: ok ? r.json.version : null, everywhere: r.json?.showsEverywhere, pod: way.pod, way: way.name, shopper: review ? shopper : null, ...body, said: ok ? (r.json.showsEverywhere ? "everywhere" : "in a few s") : who(r) });
      if (!ok) await nap(60); await nap(Math.random() * 2 * writePause); } })());
    for (let k = 0; k < readers; k++) people.push((async () => { for (let i = k; !over; i++) {
      const way = pick(ways, i), r = await ask(way, "GET", `/api/products/${id}`);
      const p = r.json?.product;
      events.push({ id, b: r.b, a: r.a, t: Date.now(), way: way.name, said: who(r), ...(p ? { got: p.id, version: p.version, price: p.price, reviews: p.reviews, newest: p.newest?.map((n) => [n.shopper, n.rating, n.comment]), from: r.json.served.from, by: r.json.served.answeredBy } : {}) });
      if (r.status !== 200) await nap(25); await nap(Math.random() * 2 * readPause); } })());
  }
  return { ids, changes, events, async stop({ settle = 4000 } = {}) {
    over = true; await Promise.all(people); await nap(settle);
    const v = { label, reads: {}, writes: {}, from: {}, by: {}, old: [], soft: 0, softLongest: 0, softSamePod: 0, wrongContent: [], foreign: 0, lost: [], books: [], slowestRead: 0, slowestWrite: 0, pages: 0 };
    const add = (m, k) => (m[k] = (m[k] ?? 0) + 1);
    for (const id of ids) {
      const c = changes.get(id).filter((x) => x.ok), byVersion = new Map(c.map((x) => [x.version, x]));
      for (const x of changes.get(id)) { add(v.writes, x.said); v.slowestWrite = Math.max(v.slowestWrite, x.a - x.b); }
      const firm = c.filter((x) => x.everywhere).sort((x, y) => x.a - y.a); let hi = 0; const firmMax = firm.map((x) => (hi = Math.max(hi, x.version)));
      for (const e of events.filter((e) => e.id === id)) {
        add(v.reads, e.said); v.slowestRead = Math.max(v.slowestRead, e.a - e.b); if (e.said !== "200") continue;
        v.pages++; add(v.from, e.from); add(v.by, e.by); if (e.got !== id) { v.foreign++; continue; }
        let lo = 0, up = firm.length; while (lo < up) { const m = (lo + up) >> 1; if (firm[m].a < e.b) lo = m + 1; else up = m; }
        if (lo && e.version < firmMax[lo - 1]) v.old.push({ id, saw: e.version, confirmed: firmMax[lo - 1], after: Math.round(e.b - firm.slice(0, lo).find((x) => x.version > e.version).a), from: e.from, by: e.by, way: e.way, at: new Date(e.t).toISOString() });
        for (const x of c) if (!x.everywhere && x.a < e.b && x.version > e.version) { const s = e.b - x.a; if (x.pod && x.pod === e.by) v.softSamePod++; v.soft++; v.softLongest = Math.max(v.softLongest, s); }
        // what the page says against what belongs to its version
        const last = [...c].filter((x) => x.price !== undefined && x.version <= e.version).sort((x, y) => y.version - x.version)[0];
        // A price change without a clear answer may have been saved: then a page with a later version may have its price, which is nobody else's. No other.
        const maybe = (price) => changes.get(id).some((x) => x.maybe && x.price === price && x.b < e.a);
        if (last && last.price !== e.price && (last.version === e.version || !maybe(e.price))) v.wrongContent.push({ id, version: e.version, price: e.price, mine: last.price });
        const at = byVersion.get(e.version), shown = at?.shopper && e.newest.find((n) => n[0] === at.shopper); if (shown) { v.compared = (v.compared ?? 0) + 1; if (shown[1] !== at.rating || shown[2] !== at.comment) v.wrongContent.push({ id, version: e.version, shown, mine: [at.shopper, at.rating, at.comment] }); }
      }
      // afterwards: every answered change is in Postgres, none doubled, and every pod and copy agrees
      const rows = new Map(psql(`SELECT shopper || '|' || rating || '|' || comment FROM reviews WHERE product_id = ${id}`).split("\n").filter(Boolean).map((l) => [l.split("|")[0], l]));
      const lastOf = new Map(); for (const x of c.filter((x) => x.shopper).sort((x, y) => x.version - y.version)) lastOf.set(x.shopper, x);
      for (const [s, x] of lastOf) { const later = changes.get(id).some((y) => y.maybe && y.shopper === s && y.a > x.b); if (!rows.has(s) || (!later && rows.get(s) !== `${s}|${x.rating}|${x.comment}`)) v.lost.push({ id, shopper: s, mine: `${x.rating}|${x.comment}`, there: rows.get(s) ?? null }); }
      const everybody = new Set(changes.get(id).filter((x) => x.shopper).map((x) => x.shopper)); for (const s of rows.keys()) if (!everybody.has(s)) v.lost.push({ id, nobodySent: s });
      const top = Math.max(1, ...c.map((x) => x.version)), version = Number(psql(`SELECT version FROM product_summaries WHERE product_id = ${id}`) || 0), sent = changes.get(id).length;
      if (version < top || version > 1 + sent) v.books.push({ id, version, answered: top, sent });
      const check = (await ask(GATEWAY, "GET", `/api/products/${id}/check`)).json; if (!check?.agrees || check.pendingRefresh !== null || check.reviews !== rows.size) v.books.push({ id, check });
      for (const way of typeof ways === "function" ? ways() : ways) { const r = await ask(way, "GET", `/api/products/${id}`); if (r.status === 200 && r.json.product.version !== version) v.books.push({ id, way: way.name, shows: r.json.product.version, version }); }
    }
    v.ok = v.pages > 0 && [...changes.values()].flat().some((x) => x.ok) && !v.old.length && !v.wrongContent.length && !v.foreign && !v.lost.length && !v.books.length && v.softLongest <= 3000 && !v.softSamePod;
    if (log) fs.writeFileSync(log, JSON.stringify({ changes: [...changes], events }));
    const s = (x) => JSON.stringify(x);
    console.log(`${v.ok ? "ok  " : "FAIL"} ${label}: reads ${s(v.reads)} from ${s(v.from)} by ${s(v.by)}; changes ${s(v.writes)}; slowest read ${Math.round(v.slowestRead)}, change ${Math.round(v.slowestWrite)} ms`);
    console.log(`     older than answered: ${v.old.length}${v.old.length ? " " + s(v.old.slice(0, 4)) : ""}; "in a few s": ${v.soft} older reads, longest ${Math.round(v.softLongest)} ms, at the same pod ${v.softSamePod}; page says something else than my books: ${v.wrongContent.length} of ${v.compared ?? 0} compared ${s(v.wrongContent.slice(0, 2))}; foreign ${v.foreign}; lost or doubled ${v.lost.length} ${s(v.lost.slice(0, 3))}; books ${v.books.length ? s(v.books).slice(0, 500) : "agree"}`);
    if (!v.ok) process.exitCode = 1; return v;
  } };
}
