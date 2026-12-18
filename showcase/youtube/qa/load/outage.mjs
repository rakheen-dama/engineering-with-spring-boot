// Viewers on the app while a clip is transcoded, and in the middle of it one container is killed for a while. Not a journey.
//
//   node load/outage.mjs [container=postgres] [away=35] [viewers=200] [seconds=150]
//
// The app must be up with a few ready clips, and nothing else may be running. Uploads files/sixty-*.mp4 (npm run checks makes it). Prints what people were told,
// the largest memory of every container, restarts, what the services logged, and how long it took until things worked again.
// Ends with 1 if an answer wasn't one the contract promises, a position got lost, something restarted, or the clip didn't get ready.
import { execFileSync, spawn } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";
import { api, docker, steps, until, uploadSixty } from "./app.mjs";

const [name = "postgres", away = 35, viewers = 200, seconds = 150] = process.argv.slice(2).map((a) => (/^\d+$/.test(a) ? Number(a) : a));
const containers = docker("ps", "--filter", "label=com.docker.compose.project=showcase-youtube", "--format", "{{.Names}}").split("\n").sort();
const short = (container) => container.replace(/^showcase-youtube-|-1$/g, "");
const told = { postgres: "database-unavailable", redis: "positions-unavailable", "video-service": "upstream-unavailable,upstream-timeout" }[name];
if (!told) throw new Error("knows what to expect without postgres, redis or video-service");

const largest = {};
let looking = true;
const memory = (async () => {
  while (looking) {
    const stats = await new Promise((done) => {
      let out = "";
      const child = spawn("docker", ["stats", "--no-stream", "--format", "{{.Name}} {{.MemUsage}}", ...containers]);
      child.stdout.on("data", (d) => (out += d));
      child.on("close", () => done(out));
    });
    for (const line of stats.trim().split("\n")) {
      const [, container, size, unit] = /^(\S+) ([\d.]+)(\w+)/.exec(line) ?? [];
      const mib = Number(size) * ({ KiB: 1 / 1024, MiB: 1, GiB: 1024 }[unit] ?? 0);
      if (container && mib > (largest[container] ?? 0)) largest[container] = mib;
    }
    await sleep(1000);
  }
})();

const since = new Date().toISOString();
const before = Object.fromEntries(containers.map((c) => [c, docker("inspect", "-f", "{{.RestartCount}}", c)]));
const people = spawn("node", [`${import.meta.dirname}/viewers.mjs`, viewers, seconds], { env: { ...process.env, ALSO: told }, stdio: "inherit" });
const peopleDone = new Promise((done) => people.on("close", done));

const problems = [];
await sleep(5000); // they arrive over the first 5 s
const clip = await uploadSixty();
const atTheKill = await until("5 pieces are done", 90, async () => ((s) => s.pieces?.done >= 5 && s.pieces)(await steps(clip)));
const container = `showcase-youtube-${name}-1`;
docker("kill", container);
const killed = Date.now();
console.log(`${name} killed with ${atTheKill.done} of ${atTheKill.total} pieces done`);
try {
  while (Date.now() < killed + away * 1000) await sleep(100); // the length of the outage is what this is about
} finally {
  docker("start", container);
}
const started = Date.now();
const after = (from = started) => `${((Date.now() - from) / 1000).toFixed(1)} s`;
await Promise.all([
  until("every service ready", 120, async () => (await api("GET", "/api/system/health")).status === "UP").then(() => console.log(`every service ready ${after()} after its start`)),
  until("the shelf", 120, () => api("GET", "/api/shelf")).then(() => console.log(`the shelf ${after()} after its start`)),
  until("the clip is ready", 240, async () => (await api("GET", `/api/clips/${clip}`)).status === "ready").then(async () => {
    const { processing } = await api("GET", `/api/clips/${clip}`);
    console.log(`the clip ready ${after()} after its start, ${processing.pieces.tries} tries for ${processing.pieces.total} pieces`);
  }),
]).catch((e) => problems.push(e.message));
if ((await peopleDone) !== 0) problems.push("the viewers: see above");
looking = false;
await memory;

for (const c of containers) {
  const now = docker("inspect", "-f", "{{.RestartCount}} {{.State.OOMKilled}}", c);
  if (now !== `${before[c]} false`) problems.push(`${short(c)}: restarts and out of memory were ${before[c]} false, are ${now}`);
}
console.table(Object.fromEntries(containers.map((c) => [short(c), { "largest MiB": Math.round(largest[c] ?? 0) }])));
for (const service of ["gateway", "video-service", "processing-service"]) {
  const log = execFileSync("sh", ["-c", `docker logs --since ${since} showcase-youtube-${service}-1 2>&1`], { encoding: "utf8", maxBuffer: 1 << 27 });
  const lines = log.split("\n").filter(Boolean).flatMap((l) => {
    try {
      const { log: { level }, message } = JSON.parse(l);
      return [`${level} ${message.split("\n")[0].replace(/[0-9a-f]{8}-[0-9a-f-]{27}/g, "<id>").slice(0, 160)}`];
    } catch {
      return [`not JSON: ${l.slice(0, 160)}`];
    }
  });
  console.log(`${service} logged ${lines.length} lines`);
  for (const [line, all] of Object.entries(Object.groupBy(lines, (l) => l))) console.log(`  ${String(all.length).padStart(4)} x ${line}`);
}
console.log(problems.length ? `WRONG:\n  ${problems.join("\n  ")}` : "nothing wrong");
process.exit(problems.length ? 1 : 0);
