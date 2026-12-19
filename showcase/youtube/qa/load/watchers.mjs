// Viewers who really fetch what they watch, at a player's pace, while files go up through the same container. Not a journey.
//
//   node load/watchers.mjs [viewers=20] [seconds at a player's pace=60] [seconds flat out=45] [uploads at once=1] [through]
//
// At a player's pace each opens some clip, takes 20 s of it at once and then a piece every 4 s, 720p and sound, as hls.js does; then the next clip. Then
// they go flat out: 16 of them take every file of one clip after another, in all qualities, as fast as they come. A calm spell and then a burst is
// what killed an edge with 64 MB; either alone seldom did. Beside them files of 40 MB are sent through the upload door, part after part, and discarded:
// during the calm spell, and with `through` during the burst as well. That is easier on the edge, not harder: storage has every upload put on the disk at
// once, and what the edge has written goes with it. An edge with 64 MB died in the burst without uploads and came through with them.
//
// The edge's cache is only put to work by more video than it holds: run load/full-shelf.mjs first, and `../run.sh down` and `up`, since an edge that
// was made alone, beside a storage that has been running, came through. Nothing else may be running.
//
// The edge's memory is read five times a second from outside its container. "Held" is what the kernel can't give back at once: not the clean copies of files,
// but what still has to be written to disk, sockets, nginx itself. That is what kills a container when it reaches the limit,
// and whether it does is luck: with 64 MB the edge held 37 to 53 and died in some runs only. So more than half of the limit is already wrong.
// Ends with 1 then, and if the edge died, a file needed more than one try, or a part of an upload wasn't taken.
import { spawn } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";
import { api, docker, sendFile, sql } from "./app.mjs";

const [viewers, paced, flatOut, uploads] = [20, 60, 45, 1].map((normal, i) => Number(process.argv[2 + i] ?? normal));
const through = process.argv[6] === "through";
const seconds = paced + flatOut;
const AT_ONCE = 16;
const EDGE = "showcase-youtube-edge-1";
const inspect = () => docker("inspect", "-f", "{{.RestartCount}} {{.State.StartedAt}}", EDGE);
const mib = (bytes) => bytes / 2 ** 20;

// ── Its memory, from outside: a look from inside would count against it ──
const fields = ["anon", "file", "file_dirty", "file_writeback", "sock", "kernel", "slab_reclaimable"];
const id = docker("inspect", "-f", "{{.Id}}", EDGE), limit = Number(docker("inspect", "-f", "{{.HostConfig.Memory}}", EDGE));
const most = Object.fromEntries(["current", "held", ...fields].map((f) => [f, 0]));
let looks = 0, killed = 0, deepest = {};
const watcher = spawn("docker", ["run", "--rm", "--name", "benchreel-edge-memory", "--network", "none", "--memory", "32m", "--cpus", "0.5", "--cgroupns", "host", "-v", "/sys/fs/cgroup:/host:ro",
  "nginx:1.30.9-alpine", "sh", "-c", `cd /host/docker; while :; do cat ${id}/memory.current ${id}/memory.stat ${id}/memory.events 2>/dev/null | tr '\\n' ';'; echo; sleep 0.2; done`],
  { stdio: ["ignore", "pipe", "inherit"] });
let rest = "";
watcher.stdout.on("data", (d) => {
  const lines = (rest + d).split("\n");
  rest = lines.pop();
  for (const line of lines) {
    const [current, ...stat] = line.split(";");
    const value = Object.fromEntries(stat.map((s) => s.split(" ")).map(([k, v]) => [k, Number(v)]));
    if (!("sock" in value)) continue; // between two starts
    const now = { current: Number(current), ...Object.fromEntries(fields.map((f) => [f, value[f]])) };
    now.held = now.current - Math.max(0, now.file - now.file_dirty - now.file_writeback) - now.slab_reclaimable;
    if (now.held > most.held) deepest = now;
    for (const f of Object.keys(most)) most[f] = Math.max(most[f], now[f]);
    killed = Math.max(killed, value.oom_kill);
    looks++;
  }
});

// ── The viewers ──
const clips = sql("SELECT id FROM clips WHERE status = 'ready' AND length_seconds >= 12 ORDER BY random()").map(([clip]) => clip);
let bytes = 0, files = 0, again = 0, lost = 0;
const times = [], from = {};
let calm = 0, end = 0; // until when
async function take(url) {
  const began = Date.now();
  for (let tries = 1; ; tries++) {
    const r = await fetch(url, { signal: AbortSignal.timeout(20_000) }).catch(() => null);
    const got = r?.status === 200 && (await r.arrayBuffer().catch(() => null));
    if (got) {
      bytes += got.byteLength;
      files++;
      times.push(Date.now() - began);
      const cache = r.headers.get("x-cache-status") ?? "not said";
      from[cache] = (from[cache] ?? 0) + 1;
      return Buffer.from(got).toString("latin1");
    }
    if (tries === 3) return void lost++; // where the player says that the clip can't be loaded
    again++;
    await sleep(1000);
  }
}
const piecesOf = (playlist) => (playlist ?? "").split("\n").filter((l) => l.endsWith(".m4s"));
const opened = async (clip) => (await api("GET", `/api/clips/${clip}/watch`)).playlistUrl.replace(/[^/]*$/, "");
async function watch(n) {
  await sleep((n * 10_000) / viewers); // they don't all arrive in one moment
  for (let c = n; Date.now() < calm; c += viewers) {
    const base = await opened(clips[c % clips.length]);
    const master = (await take(`${base}master.m3u8`)) ?? "";
    const lists = [master.split("\n").find((l) => /^\d+p\/index\.m3u8$/.test(l)), /URI="(sound\/index\.m3u8)"/.exec(master)?.[1]].filter(Boolean);
    const streams = await Promise.all(lists.map(async (list) => ({ at: base + list.replace("index.m3u8", ""), pieces: piecesOf(await take(base + list)) })));
    await Promise.all(streams.map((s) => take(`${s.at}init.mp4`)));
    const began = Date.now();
    for (let i = 0; i < Math.max(0, ...streams.map((s) => s.pieces.length)) && Date.now() < calm; i++) {
      await Promise.all(streams.filter((s) => s.pieces[i]).map((s) => take(s.at + s.pieces[i])));
      await sleep(Math.max(0, Math.min(calm, began + (i - 4) * 4000) - Date.now()));
    }
  }
}
async function burst() {
  for (let c = 0; Date.now() < end; c++) {
    const base = await opened(clips[c % clips.length]);
    const lists = ((await take(`${base}master.m3u8`)) ?? "").match(/(\d+p|sound)\/index\.m3u8/g) ?? [];
    const all = (await Promise.all(lists.map(async (list) => piecesOf(await take(base + list)).map((piece) => list.replace("index.m3u8", piece))))).flat();
    await Promise.all(Array.from({ length: AT_ONCE }, async () => {
      for (let file = all.pop(); file && Date.now() < end; file = all.pop()) await take(base + file);
    }));
  }
}

// ── The makers ──
const parts = [];
let sent = 0;
const broken = [];
async function maker() {
  while (Date.now() < (through ? end : calm)) {
    let clip;
    try {
      clip = await sendFile("forty-megabytes", "QA load, sent and discarded", (ms) => parts.push(ms));
      sent++;
    } catch (e) {
      broken.push(`${e.message} ${e.cause?.code ?? ""}`.trim());
      await sleep(1000);
    }
    // Also one that broke off; its id isn't known then.
    for (const [open] of clip ? [[clip]] : sql("SELECT id FROM clips WHERE title = 'QA load, sent and discarded' AND status = 'unfinished'")) await api("DELETE", `/api/uploads/${open}`).catch(() => {});
  }
}

const before = inspect();
while (looks === 0) await sleep(100);
console.log(`${viewers} viewers for ${paced} s at a player's pace, then ${flatOut} s flat out; ${clips.length} clips, ${uploads} upload(s) at once${through ? " all the while" : ", not during the burst"}; the edge may have ${mib(limit)} MiB`);
calm = Date.now() + paced * 1000;
end = calm + flatOut * 1000;
await Promise.all([Promise.all(Array.from({ length: viewers }, (_, n) => watch(n))).then(burst), ...Array.from({ length: uploads }, maker)]);
const after = inspect();
docker("stop", "-t", "1", "benchreel-edge-memory");

const at = (all, share) => all.sort((a, b) => a - b)[Math.min(all.length - 1, Math.floor(all.length * share))] ?? 0;
console.log(`watched: ${files} files, ${((bytes * 8) / seconds / 1e6).toFixed(0)} Mbit/s, from the edge's cache ${JSON.stringify(from)}; median ${at(times, 0.5)} ms, 95 of 100 within ${at(times, 0.95)} ms, slowest ${at(times, 1)} ms; ${again} asked for again, ${lost} given up`);
console.log(`sent up: ${sent} files of 40 MB, ${parts.length} parts; median ${at(parts, 0.5)} ms, slowest ${at(parts, 1)} ms; ${broken.length} broke off${broken.length ? `: ${[...new Set(broken)].join("; ")}` : ""}`);
console.log(`memory, MiB, the most in ${looks} looks: ${Object.entries(most).map(([f, v]) => `${f} ${mib(v).toFixed(1)}`).join(", ")}`);
console.log(`when most was held: ${Object.entries(deepest).map(([f, v]) => `${f} ${mib(v).toFixed(1)}`).join(", ")}`);
const cache = docker("exec", EDGE, "du", "-sm", "/var/cache/nginx/media").split("\t")[0];
console.log(`its cache on the disk: ${cache} MiB`);
const died = before !== after;
console.log(`the edge: ${died ? `WRONG: died ${Number(after.split(" ")[0]) - Number(before.split(" ")[0])} time(s), killed for memory ${killed}` : "lived"}`);
const tight = most.held > limit / 2;
if (tight) console.log(`WRONG: ${mib(most.held).toFixed(0)} of ${mib(limit)} MiB could not be given back: no room for a larger burst`);
process.exit(died || tight || again || lost || broken.length ? 1 : 0);
