// The independent QA: two or more parts away at once, frozen parts, two loan-counters. Forty desks hand in 500 loans a second meanwhile, and every
// answer of the board, the titles, the sheets and the shards is held against what had been answered and sent by then (qa-books.ts).
//   node exploratory/qa-faults.ts <name>[,<name>...] [times=1] [loans a second=500]        no name: lists them
// Exit 1 if anything was wrong. Not a journey.
import { appendFileSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";
import { Books, say } from "./qa-books.ts";
import { audit, close, cut, docker, freeze, join, kill, open, ready, slow, start, state, stop, thaw, until } from "./qa-parts.ts";

const s = (n: number) => sleep(n * 1000);
const any = (a: number, b: number) => s(a + Math.random() * (b - a));
const two = "loan-counter#2";
const scenes: Record<string, () => Promise<void>> = {
  // two parts at once
  "shard+kafka": async () => { await close(1); await s(4); await kill("kafka"); await s(10); await open(1); await s(5); await start("kafka"); },
  "kafka+shard0": async () => { await kill("kafka"); await s(3); await close(0); await s(5); await start("kafka"); await s(22); await open(0); },
  "redis+counter": async () => { await kill("redis"); await s(1.5); await kill("loan-counter"); await s(10); await start("loan-counter"); await s(8); await start("redis"); },
  "counter+redis": async () => { await kill("loan-counter"); await s(6); await kill("redis"); await s(6); await start("redis"); await s(8); await start("loan-counter"); },
  "ingest+shard": async () => { await close(2); await s(5); await kill("loan-ingest"); await start("loan-ingest"); await any(6, 11); await kill("loan-ingest"); await start("loan-ingest"); await s(16); await open(2); },
  "postgres+kafka": async () => { await kill("postgres", "kafka"); await s(8); await start("kafka"); await s(18); await start("postgres"); },
  "kafka+postgres": async () => { await kill("postgres", "kafka"); await s(6); await start("postgres"); await s(8); await start("kafka"); },
  "counter+kafka": async () => { await kill("kafka"); await s(1); await kill("loan-counter"); await s(5); await start("loan-counter"); await s(8); await start("kafka"); },
  "titles+redis+kafka": async () => { await kill("top-titles", "redis", "kafka"); await s(8); await start("top-titles"); await s(4); await start("redis"); await s(8); await start("kafka"); },
  // again and again
  "postgres-again": async () => { for (let i = 0; i < 6; i++) { await kill("postgres"); await any(0.5, 3); await start("postgres"); await any(1.5, 9); } },
  "kafka-again": async () => { for (let i = 0; i < 5; i++) { await kill("kafka"); await any(0.5, 2); await start("kafka"); await any(3, 15); } },
  "counter-again": async () => { for (let i = 0; i < 7; i++) { await kill("loan-counter"); await start("loan-counter"); await any(3, 11); } },
  "ingest-again": async () => { for (let i = 0; i < 5; i++) { await (i % 2 ? stop : kill)("loan-ingest"); await start("loan-ingest"); await any(6, 14); } },
  "stop-counter": async () => { for (let i = 0; i < 4; i++) { await stop("loan-counter"); await start("loan-counter"); await any(6, 11); } },
  // frozen
  "ice-counter-15": async () => { await freeze("loan-counter"); await s(15); await thaw("loan-counter"); },
  "ice-counter-90": async () => { await freeze("loan-counter"); await s(90); await thaw("loan-counter"); },
  "ice-counter-short": async () => { for (let i = 0; i < 6; i++) { await freeze("loan-counter"); await any(1, 12); await thaw("loan-counter"); await any(0.3, 4); } },
  "ice-postgres-20": async () => { await freeze("postgres"); await s(20); await thaw("postgres"); },
  "ice-postgres-75": async () => { await freeze("postgres"); await s(75); await thaw("postgres"); },
  "ice-kafka-15": async () => { await freeze("kafka"); await s(15); await thaw("kafka"); },
  "ice-kafka-75": async () => { await freeze("kafka"); await s(75); await thaw("kafka"); },
  "ice-ingest": async () => { for (const t of [3, 9, 14, 35]) { await freeze("loan-ingest"); await s(t); await thaw("loan-ingest"); await any(1, 4); } },
  "ice-edge": async () => { await freeze("gateway"); await s(20); await thaw("gateway"); await s(3); await freeze("top-titles"); await s(5); await freeze("redis"); await s(15); await thaw("top-titles"); await s(5); await thaw("redis"); },
  "ice-postgres-kill-counter": async () => { await freeze("postgres"); await s(3); await kill("loan-counter"); await start("loan-counter"); await s(20); await thaw("postgres"); },
  "ice-counter-kill-kafka": async () => { await freeze("loan-counter"); await s(2); await kill("kafka"); await s(2); await start("kafka"); await s(22); await thaw("loan-counter"); },
  // two loan-counters
  "two-ice": async () => { await freeze("loan-counter"); await s(30); await thaw("loan-counter"); await s(4); await freeze(two); await s(15); await thaw(two); },
  "two-ice-short": async () => { for (let i = 0; i < 6; i++) { const one = i % 2 ? two : "loan-counter"; await freeze(one); await any(8, 16); await thaw(one); await any(0.2, 3); } },
  "two-ice-shard": async () => { await freeze("loan-counter"); await s(6); await close(3); await s(9); await thaw("loan-counter"); await s(6); await open(3); await s(4); await kill(two); await s(3); await start(two); },
  "two-kill": async () => { for (let i = 0; i < 5; i++) { const one = i % 2 ? two : "loan-counter"; await (i % 3 ? kill : stop)(one); await any(1, 12); await start(one); await any(2, 9); } },
  "two-ice-postgres": async () => { await freeze("loan-counter"); await s(3); await freeze("postgres"); await s(18); await thaw("postgres"); await s(2); await thaw("loan-counter"); },
  // there, and far too slow: time runs out at every possible place
  "slow-kafka": async () => { for (const c of [0.05, 0.1, 0.2]) { await slow("kafka", c); await s(15); await slow("kafka", 1); await s(5); } },
  "slow-postgres": async () => { for (const c of [0.02, 0.05, 0.1]) { await slow("postgres", c); await s(15); await slow("postgres", 1); await s(5); } },
  "slow-counter": async () => { for (const c of [0.05, 0.1, 0.2]) { await slow("loan-counter", c); await s(15); await slow("loan-counter", 1); await s(5); } },
  "slow-ingest+kafka": async () => { await slow("loan-ingest", 0.1); await s(8); await slow("kafka", 0.1); await s(15); await slow("loan-ingest", 1); await s(5); await slow("kafka", 1); },
  "slow-redis+titles": async () => { await slow("redis", 0.01); await s(15); await slow("top-titles", 0.1); await s(15); await slow("redis", 0.5); await s(5); await slow("top-titles", 1); },
  // everything, and the network
  "power-cut": async () => { const all = ["gateway", "loan-ingest", "loan-counter", "top-titles", "postgres", "kafka", "redis", "desks"]; await kill(...all); await s(3); for (const one of all.sort(() => Math.random() - 0.5)) { await start(one); await any(0, 2); } },
  "cut-counter": async () => { await cut("loan-counter"); await s(25); await join("loan-counter"); },
  "cut-kafka": async () => { await cut("kafka"); await s(20); await join("kafka"); },
  "cut-ingest": async () => { await cut("loan-ingest"); await s(14); await join("loan-ingest"); },
};

const names = process.argv[2]?.split(",") ?? [];
if (!names.length || names.some((n) => !scenes[n])) { console.log(Object.keys(scenes).join("\n")); process.exit(2); }
const [times, rate] = [Number(process.argv[3] ?? 1), Number(process.argv[4] ?? 500)];
let bad = 0;
for (let n = 0; n < times; n++) for (const name of names) {
  await until(90_000, "everything is ready", ready);
  await s(3);
  const before = await state(), books = new Books(name.replace(/[^a-z0-9]/g, "").slice(0, 12)), began = Date.now();
  say(`### ${name}`);
  await books.begin();
  let over = false;
  const lending = books.lend(rate, () => over);
  await any(6, 8);
  let broke = "";
  try { await scenes[name](); } catch (e) { broke = (e as Error).message; }
  const back = Date.now();
  await s(5);
  over = true;
  const handedIn = await Promise.race([lending.then(() => true), s(120).then(() => false)]);
  if (!handedIn) books.complain("after 120 s not everything was handed in");
  const last = Math.max(...books.handed.map((h) => h.got ?? 0));
  const counted = await books.exact(90);
  await s(4); // and a little later it still is
  await books.stop();
  const claims = books.judge();
  const noticed = [500, 2000].map((ms) => books.ifItClaimed(ms));
  const right = new Map([...books.ever()]);
  books.wrong.push(...(await audit({ prefix: books.prefix, counts: right }).catch((e) => [`the audit: ${e.message}`])));
  const after = await state();
  for (const [c, was] of before) if (after.get(c) !== was) books.wrong.push(`${c}: was "${was}", is "${after.get(c)}"`);
  if (broke) books.wrong.push(`setup: ${broke}`);
  const line = `${name}: ${books.wrong.length ? `WRONG ${books.wrong.length}` : "ok"}; ${books.loans} loans in ${books.handed.length} requests, ${claims} claims held (claiming 0.5 s or 2 s more would be ${noticed.join(" or ")} complaints); last 202 ${((last - back) / 1000).toFixed(1)} s after everything was back, counted ${counted.toFixed(1)} s later; slowest: handing in ${books.slowest.in} ms, looking ${books.slowest.board} ms; ${((Date.now() - began) / 1000).toFixed(0)} s`;
  say(line);
  say(`   handing in: ${[...books.answers].map(([k, v]) => `${k} x${v}`).join(", ")}`);
  if (books.odd.size) say(`   looking: ${[...books.odd].map(([k, v]) => `${k} x${v}`).join(", ")}`);
  const kinds = Object.entries(Object.groupBy(books.wrong, (w) => w.slice(0, 18)));
  for (const [, all] of kinds) for (const w of all!.slice(0, 4)) say(`   WRONG (${all!.length} like it) ${w}`);
  if (process.env.QA_LOG) appendFileSync(process.env.QA_LOG, `${new Date().toISOString()} ${line}\n${books.wrong.slice(0, 40).map((w) => `      ${w}\n`).join("")}`);
  if (books.wrong.length) bad++;
}
say(bad ? `WRONG in ${bad}` : "nothing wrong");
process.exit(bad ? 1 : 0);
