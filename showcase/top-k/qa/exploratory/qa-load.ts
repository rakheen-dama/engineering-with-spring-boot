// The independent QA: 2,000 loans a second and 50 open boards for ten minutes, each loan and each answer in the books (qa-books.ts).
//   node exploratory/qa-load.ts [minutes=10] [outages]          outages: loan-counter killed for 20 s, a shard closed for 30 s with loan-ingest killed in it, Kafka killed for 15 s
import { execFileSync } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";
import { Agent } from "node:http";
import { ask, Books, say } from "./qa-books.ts";
import { audit, close, kill, open, ready, start, state, until } from "./qa-parts.ts";

const minutes = Number(process.argv[2] ?? 10), outages = process.argv[3] === "outages";
await until(90_000, "ready", ready);
const before = await state(), books = new Books(outages ? "loado" : "load", 200), began = Date.now();
await books.begin();
let over = false;
const took: number[] = [], failed = new Map<string, number>(), lag: [number, number, number][] = [], memory = new Map<string, number[]>();
const readers = Promise.all(Array.from({ length: 50 }, async (_, i) => {
  await sleep(i * 40);
  const agent = new Agent({ keepAlive: true, maxSockets: 1 }), w = ["last-60-minutes", "today", "this-month", "ever"][i % 4];
  while (!over) { const a = await ask("GET", `/v1/board/${w}`, { agent, ms: 5000 }); took.push(a.got - a.sent); if (a.status !== 200) failed.set(`${a.status} ${a.body?.code ?? a.text}`, (failed.get(`${a.status} ${a.body?.code ?? a.text}`) ?? 0) + 1); await sleep(Math.max(0, 1800 + Math.random() * 400 - (a.got - a.sent))); }
  agent.destroy();
}));
const meter = (async () => {
  for (let i = 0; !over; i++) {
    const b = await ask("GET", "/v1/board/ever?limit=1");
    if (b.status === 200) lag.push([Date.now() - began, Date.parse(b.body.serverTime) - Date.parse(b.body.countedUpTo), b.body.waiting]);
    if (i % 10 === 0) { const t = await new Promise<string>((ok) => import("node:child_process").then(({ execFile }) => execFile("docker", ["stats", "--no-stream", "--format", "{{.Name}} {{.MemPerc}} {{.MemUsage}}"], (_, out) => ok(out)))); for (const l of t.split("\n").filter((l) => l.startsWith("showcase-top-k"))) { const [n, p] = l.split(" "); (memory.get(n) ?? memory.set(n, []).get(n)!).push(parseFloat(p)); } }
    await sleep(900);
  }
})();
const lending = books.lend(2000, () => Date.now() > began + minutes * 60_000);
const back: [string, number][] = [];
if (outages) {
  const t = (m: number) => sleep(Math.max(0, began + m * 60_000 - Date.now()));
  await t(1.5); await kill("loan-counter"); await sleep(20_000); await start("loan-counter"); back.push(["loan-counter", Date.now()]);
  await t(4); await close(1); await sleep(8000); await kill("loan-ingest"); await start("loan-ingest"); await sleep(22_000); await open(1); back.push(["shard and loan-ingest", Date.now()]);
  await t(6.5); await kill("kafka"); await sleep(15_000); await start("kafka"); back.push(["Kafka", Date.now()]);
}
await lending;
const counted = await books.exact(120);
over = true; await readers; await meter; await books.stop();
const claims = books.judge();
books.wrong.push(...(await audit({ prefix: books.prefix, counts: books.ever() })));
const after = await state(); for (const [c, was] of before) if (after.get(c) !== was) books.wrong.push(`${c}: was ${was}, is ${after.get(c)}`);
const at = (all: number[], q: number) => [...all].sort((a, b) => a - b)[Math.min(all.length - 1, Math.floor(all.length * q))];
say(`${books.loans} loans in ${books.handed.length} requests, ${took.length} looks by 50 readers, ${claims} claims held; counted ${counted.toFixed(1)} s after the last 202`);
say(`handing in: ${[...books.answers].map(([k, v]) => `${k} x${v}`).join(", ")}; slowest ${books.slowest.in} ms; from the first try to the 202: median ${at(books.handed.map((h) => h.got! - h.sent), 0.5)}, p99 ${at(books.handed.map((h) => h.got! - h.sent), 0.99)} ms`);
say(`looking: median ${at(took, 0.5)} ms, p99 ${at(took, 0.99)}, slowest ${at(took, 1)}; not 200: ${[...failed].map(([k, v]) => `${k} x${v}`).join(", ") || "none"}`);
for (let m = 0; m < minutes; m++) { const l = lag.filter(([t]) => t >= m * 60_000 && t < (m + 1) * 60_000); say(`minute ${m + 1}: behind by ${(at(l.map((x) => x[1]), 0.5) / 1000).toFixed(1)} s (median), ${(at(l.map((x) => x[1]), 1) / 1000).toFixed(1)} s at most; waiting ${at(l.map((x) => x[2]), 1)} at most`); }
for (const [what, when] of back) { const again = lag.find(([t, behind]) => t > when - began && behind < 5000); say(`${what} back at ${((when - began) / 1000).toFixed(0)} s, less than 5 s behind ${again ? ((again[0] - (when - began)) / 1000).toFixed(1) : "never"} s later`); }
for (const [n, all] of memory) say(`${n.replace("showcase-top-k-", "")}: memory ${all.filter((_, i) => i % Math.ceil(all.length / 10) === 0).join(" ")} % of its limit, most ${Math.max(...all)}`);
for (const [, all] of Object.entries(Object.groupBy(books.wrong, (w) => w.slice(0, 18)))) for (const w of all!.slice(0, 4)) say(`WRONG (${all!.length} like it) ${w}`);
void execFileSync;
process.exit(books.wrong.length ? 1 : 0);
