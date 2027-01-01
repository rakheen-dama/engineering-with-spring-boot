import http from "node:http";
import { BASE, newProduct, sql } from "./lib.mjs";

// Writers and readers at once, and a judge. For every answer to a read it knows which changes had been confirmed before
// the read began. A change is confirmed either "everywhere" (from now on nobody may see an older page) or "in a few
// seconds" (the README allows 3 s, at other instances than the one that made it).

export const ONE = BASE;
export const TWO = "http://127.0.0.1:31141";      // app-2 itself: compose.direct.yaml
const agent = new http.Agent({ keepAlive: true, maxSockets: Infinity });

export const call = (method, url, body) => new Promise((resolve) => {
  const began = performance.now();
  const end = (status, json) => resolve({ status, json, ms: performance.now() - began });
  const request = http.request(url, { method, agent, timeout: 15_000, headers: { "Content-Type": "application/json" } }, (response) => {
    let text = "";
    response.on("data", (d) => (text += d)).on("error", (e) => end(0, { code: e.code }));
    response.on("end", () => { try { end(response.statusCode, text ? JSON.parse(text) : null); } catch { end(response.statusCode, { code: "not JSON" }); } });
  });
  request.on("timeout", () => request.destroy(Object.assign(new Error(), { code: "TIMEOUT" }))).on("error", (e) => end(0, { code: e.code ?? e.message }));
  request.end(body === undefined ? undefined : JSON.stringify(body));
});
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const add = (map, key) => (map[key] = (map[key] ?? 0) + 1);

/**
 * Writes to and reads from `products` new products until `during` is over (or for `seconds`). `gateway`: several instances are
 * behind the one address, so nobody knows which of them made a change.
 */
export async function race({ label, products = 4, writers = 2, readers = 5, writePause = 50, readPause = 5, writeTo = [ONE], readFrom = [ONE],
  seconds = 10, during, settle = 4_000, gateway = false }) {
  const shop = [];
  for (let i = 0; i < products; i++) shop.push({ id: await newProduct(`race-${label}`.replace(/[^A-Za-z0-9-]/g, "-").slice(0, 20)), firm: 1, firmAt: 0, soft: [], reviews: new Map(), prices: new Map() });
  const tally = { reads: {}, writes: {}, from: {}, old: [], wrongPrice: 0, slowestRead: 0, slowestWrite: 0, back: 0 };
  const soft = { count: 0, longest: 0, over3: 0, sameInstance: 0, sameLongest: 0 };
  const wrongProduct = [];
  let over = false;
  const people = [];
  let n = 0;
  for (const p of shop) {
    for (let w = 0; w < writers; w++) people.push((async () => {
      for (let i = 0; !over; i++) {
        const base = writeTo[n++ % writeTo.length], price = (w + i) % 3 === 0;
        const body = price ? { price: (100 + ((n * 7) % 90_000)) / 100 } : { rating: 1 + (i % 5), comment: `${w}/${i}` };
        const shopper = `w${w}-${i % 7}`;
        const a = await call("PUT", `${base}/api/products/${p.id}/${price ? "price" : `reviews/${shopper}`}`, body);
        tally.slowestWrite = Math.max(tally.slowestWrite, a.ms);
        add(tally.writes, a.status >= 200 && a.status < 300 ? (a.json.showsEverywhere ? "everywhere" : "in a few s") : `${a.status} ${a.json?.code ?? ""}`);
        if (a.status >= 200 && a.status < 300) {
          const at = performance.now();
          if (price) p.prices.set(a.json.version, body.price); else p.reviews.set(shopper, Math.max(a.json.version, p.reviews.get(shopper) ?? 0));
          if (a.json.showsEverywhere) { if (a.json.version > p.firm) { p.firm = a.json.version; p.firmAt = at; } }
          else p.soft.push({ version: a.json.version, at, base });
        } else await wait(50);
        if (writePause) await wait(Math.random() * 2 * writePause);
      }
    })());
    for (let r = 0; r < readers; r++) people.push((async () => {
      for (let i = r; !over; i++) {
        const base = readFrom[i % readFrom.length], firm = p.firm, firmAt = p.firmAt, at = performance.now();
        const a = await call("GET", `${base}/api/products/${p.id}`);
        tally.slowestRead = Math.max(tally.slowestRead, a.ms);
        add(tally.reads, a.status === 200 ? "200" : `${a.status} ${a.json?.code ?? ""}`);
        if (a.status === 200) {
          add(tally.from, a.json.served.from);
          const { id, version, price } = a.json.product;
          if (id !== p.id) { wrongProduct.push({ asked: p.id, got: id, from: a.json.served.from, by: a.json.served.answeredBy, at: new Date().toISOString() }); continue; }
          if (version < firm) tally.old.push({ product: p.id, saw: version, confirmed: firm, sAfter: +((at - firmAt) / 1000).toFixed(3), from: a.json.served.from, by: a.json.served.answeredBy, at: new Date().toISOString() });
          const first = p.soft.find((s) => s.version > version && s.at < at);       // the change it misses longest (saved in order, almost)
          if (first) { const s = (at - first.at) / 1000; soft.count++; soft.longest = Math.max(soft.longest, s); if (s > 3) soft.over3++; if (first.base === base) { soft.sameInstance++; soft.sameLongest = Math.max(soft.sameLongest, s); soft.sameFrom = a.json.served; } }
          if (p.prices.has(version) && p.prices.get(version) !== price) tally.wrongPrice++;
        } else await wait(20);
        if (readPause) await wait(Math.random() * 2 * readPause);
      }
    })());
  }
  let failure;
  try { await (during ? during(shop) : wait(seconds * 1000)); } catch (e) { failure = e; }
  over = true;
  await Promise.all(people);
  if (failure) throw failure;
  await wait(settle);
  const wrong = [];
  for (const p of shop) {
    const c = await call("GET", `${readFrom[0]}/api/products/${p.id}/check`);
    const last = Math.max(p.firm, ...p.soft.map((s) => s.version));
    if (!c.json?.agrees || c.json.pendingRefresh !== null || c.json.version < last) wrong.push({ product: p.id, ...c.json });
    const there = new Set(sql(`SELECT shopper FROM reviews WHERE product_id = ${p.id}`).split("\n"));
    for (const s of p.reviews.keys()) if (!there.has(s)) wrong.push({ product: p.id, lost: s });
  }
  // Nothing read or nothing changed shows nothing. At the instance that made a change nobody may miss it, whatever its answer said.
  const tried = tally.reads["200"] > 0 && (tally.writes.everywhere ?? 0) + (tally.writes["in a few s"] ?? 0) > 0;
  const ok = tried && !tally.old.length && !wrongProduct.length && !wrong.length && !tally.wrongPrice && soft.longest <= 3 && (gateway || soft.sameInstance === 0);
  console.log(`${ok ? "ok  " : "FAIL"} ${label}: reads ${JSON.stringify(tally.reads)} ${JSON.stringify(tally.from)}; writes ${JSON.stringify(tally.writes)}; slowest read ${Math.round(tally.slowestRead)} ms, write ${Math.round(tally.slowestWrite)} ms`);
  console.log(`     older than confirmed: ${tally.old.length}${tally.old.length ? ` ${JSON.stringify(tally.old.slice(0, 3))} … longest after ${Math.max(...tally.old.map((o) => o.sAfter))} s` : ""}; "in a few s": ${soft.count} older reads, the last ${soft.longest.toFixed(2)} s after (${soft.over3} after more than 3 s), ${soft.sameInstance} at the instance that made it${soft.sameInstance ? `, the last ${soft.sameLongest.toFixed(2)} s after ${JSON.stringify(soft.sameFrom)}` : ""}; books ${wrong.length ? JSON.stringify(wrong).slice(0, 600) : "agree"}`);
  if (wrongProduct.length) console.log(`     ANOTHER PRODUCT'S PAGE: ${wrongProduct.length} times, e.g. ${JSON.stringify(wrongProduct.slice(0, 3))}`);
  if (!tried) console.log("     NOTHING WAS SHOWN: no page was read, or no change was made");
  if (!ok) process.exitCode = 1;
  return { ...tally, soft, wrong, ok, shop };
}
