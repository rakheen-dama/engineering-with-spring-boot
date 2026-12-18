// Exploratory (QA 2026-12-18): a rush for "best available" on the largest event the app allows (50 x 60 seats), and
// what everybody else sees meanwhile: the health probe on the management port and a buyer at another event.
// node best-available-rush.mjs [buyers=400] [together=2]
import { books, call, check, done, event, hold, sleep, tally } from "./lib.mjs";
const buyers = Number(process.argv[2] ?? 400), together = Number(process.argv[3] ?? 2);
const ready = process.env.READY_URL ?? "http://localhost:31150/actuator/health/readiness";
const big = await event("rush", 50, 60), quiet = await event("quiet", 5, 10);
const T = Date.now().toString(36), probes = [], others = [];
let running = true;
const timed = async (f) => { const t = Date.now(); const r = await f().catch((e) => ({ status: String(e.name) })); return { ms: Date.now() - t, status: r.status, code: r.code, text: r.code ? null : r.text }; };
const loop = async (into, f) => { while (running) { into.push(await timed(f)); await sleep(200); } };
const side = [loop(probes, () => fetch(ready, { signal: AbortSignal.timeout(10_000) })), loop(others, () => call("GET", `/api/events/${quiet}`))];
await sleep(1000);
const t0 = Date.now();
const answers = await Promise.all(Array.from({ length: buyers }, (_, i) => timed(() => hold(big, `rush-${T}-${i}`, { bestAvailable: together }))));
const took = Date.now() - t0;
running = false;
await Promise.all(side);
const foreign = new Set(answers.filter((x) => x.status >= 500 && !x.code).map((x) => x.text?.slice(0, 160)));
if (foreign.size) console.log("5xx without a code (not the app's):", [...foreign]);
const worst = (a) => Math.max(...a.map((x) => x.ms));
console.log(`${buyers} buyers, best ${together} of 3,000 seats: ${took} ms`, tally(answers), `slowest ${worst(answers)} ms`);
console.log("readiness:", tally(probes), `slowest ${worst(probes)} ms, over 1 s: ${probes.filter((x) => x.ms > 1000).length} of ${probes.length}`);
console.log("another event's page:", tally(others), `slowest ${worst(others)} ms`);
check("nobody was told the database is unavailable", !answers.concat(others).some((x) => x.code === "database-unavailable"));
check("readiness stayed UP", probes.every((x) => x.status === 200));
check("another event's page kept working", others.every((x) => x.status === 200));
await books(big, "rush");
done();
