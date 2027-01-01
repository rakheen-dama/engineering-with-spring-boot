import http from "node:http";
import { ask, BASE, cacheInUse, container, containers, newProduct, pause, play, queries, redis, report, sql, until } from "./lib.mjs";

// Beyond the journeys (PLAN.md section 6): more people than there are places, reviews that arrive together, made-up
// product numbers, Redis emptied by hand under load, Postgres frozen.

const started = () => containers.startedAt("app");
const startedBefore = started();
const agent = new http.Agent({ maxSockets: Infinity });
/** An answer that isn't the app's has no code: the cluster's Gateway, say. */
const codeOf = (text) => { try { return JSON.parse(text).code; } catch { return `not JSON: ${text.slice(0, 40)}`; } };
const open = (path) => new Promise((resolve) => {
  const asked = performance.now();
  const request = http.get(BASE + path, { agent, timeout: 15_000 }, (response) => {
    let text = "";
    response.on("data", (d) => (text += d)).on("end", () => resolve({ status: response.statusCode, code: codeOf(text), ms: performance.now() - asked }));
  });
  request.on("timeout", () => request.destroy(new Error("timeout"))).on("error", (e) => resolve({ status: 0, code: e.code ?? e.message, ms: performance.now() - asked }));
});
const count = (answers) => answers.reduce((all, a) => ({ ...all, [`${a.status} ${a.code ?? ""}`.trim()]: (all[`${a.status} ${a.code ?? ""}`.trim()] ?? 0) + 1 }), {});

await cacheInUse();

// 1,000 at once, on a page nobody has cached
const rush = await newProduct("thousand");
let before = queries();
const thousand = await Promise.all(Array.from({ length: 1_000 }, () => open(`/api/products/${rush}`)));
report([
  ["1,000 visitors at once: the page or busy, nothing else", thousand.every((a) => a.status === 200 || a.code === "busy"), JSON.stringify(count(thousand))],
  ["  queries", queries() - before <= 2, `+${queries() - before}`],
  ["  the app is the same process", started() === startedBefore, started()],
]);

// 20 reviews of one product at once
await cacheInUse();
const popular = await newProduct("twenty");
const reviews = await Promise.all(Array.from({ length: 20 }, (_, i) => ask("PUT", `/api/products/${popular}/reviews/r-${i}`, { rating: 1 + (i % 5), comment: "" })));
const check = (await ask("GET", `/api/products/${popular}/check`)).json;
report([["20 reviews at once: all in, the books agree", reviews.every((r) => r.status === 201) && check.reviews === 20 && check.agrees && check.pendingRefresh === null,
  `${JSON.stringify(count(reviews))}, ${check.reviews} counted, slowest ${Math.max(...reviews.map((r) => r.ms))} ms`]]);

// Made-up product numbers beside a cached page
await ask("GET", `/api/products/${popular}`);
const madeUp = await Promise.all(Array.from({ length: 300 }, (_, i) => open(`/api/products/${900_000_000 + i}`)));
report([
  ["300 made-up numbers: 404 (or busy)", madeUp.every((a) => a.status === 404 || a.code === "busy"), JSON.stringify(count(madeUp))],
  ["  nothing about them is kept in Redis", redis("--scan", "--pattern", "product:9000000*") === "", "no keys"],
]);

// FLUSHALL under load
const flushed = await newProduct("flushed");
before = queries();
const running = play({ scenario: "stream", productId: flushed, readsPerSecond: 200, seconds: 15, reviewEverySeconds: 1 });
for (let i = 0; i < 10; i++) {
  await pause(1_300);
  redis("FLUSHALL");
}
const emptied = await running;
await pause(1_500);
const books = (await ask("GET", `/api/products/${flushed}/check`)).json;
report([
  ["Redis emptied 10 times under 200 reads a second: no error", emptied.told.error + emptied.told.busy === 0, JSON.stringify(emptied.told)],
  ["  pages older than a confirmed review", emptied.olderThanConfirmed === 0, emptied.olderThanConfirmed],
  ["  the books agree", books.agrees && books.reviews === 15, `${books.reviews} reviews, ${queries() - before} queries`],
]);

// Postgres frozen
await ask("GET", `/api/products/${flushed}`);
const uncached = await newProduct("frozen");
container("pause", "postgres");
const frozen = {};
try {
  frozen.cached = await Promise.all(Array.from({ length: 20 }, () => open(`/api/products/${flushed}`)));
  frozen.page = await ask("GET", `/api/products/${uncached}`);
  frozen.list = await ask("GET", "/api/products?category=pots");
  frozen.older = await ask("GET", `/api/products/${flushed}/reviews`);
  frozen.review = await ask("PUT", `/api/products/${flushed}/reviews/late`, { rating: 3, comment: "" });
} finally {
  container("unpause", "postgres");
}
await until("the database is back", async () => (await ask("GET", "/api/system/health")).json.status === "UP");
const again = await ask("PUT", `/api/products/${flushed}/reviews/late`, { rating: 3, comment: "" });
const finally_ = (await ask("GET", `/api/products/${flushed}/check`)).json;
const late = ({ status, json, ms }) => `${status} ${json.code ?? ""} after ${ms} ms`;
report([
  ["Postgres frozen: cached pages go on", frozen.cached.every((a) => a.status === 200), `${JSON.stringify(count(frozen.cached))}, slowest ${Math.round(Math.max(...frozen.cached.map((a) => a.ms)))} ms`],
  ["  a page that isn't cached, within 5 s", frozen.page.status === 503 && frozen.page.ms <= 5_000, late(frozen.page)],
  ["  a list, within 4 s", frozen.list.status === 503 && frozen.list.ms <= 4_000, late(frozen.list)],
  ["  older reviews, within 4 s", frozen.older.status === 503 && frozen.older.ms <= 4_000, late(frozen.older)],
  ["  a review, within 4 s", frozen.review.status === 503 && frozen.review.ms <= 4_000, late(frozen.review)],
  ["  sent again afterwards: in once, the books agree", again.status < 300 && finally_.reviews === 16 && finally_.agrees, `${again.status}, ${finally_.reviews} reviews`],
  ["no note is left", sql("SELECT count(*) FROM pending_refreshes") === "0", "0"],
  ["the app was never restarted", started() === startedBefore, started()],
]);
agent.destroy();
