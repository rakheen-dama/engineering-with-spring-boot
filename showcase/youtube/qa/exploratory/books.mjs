// The books, at the end of a run: every clip the makers finished is ready and whole, or refused with a reason; nothing is stuck;
// no work files are left; positions in Redis and Postgres agree. Changes nothing.
//
//   node exploratory/books.mjs [--deep]      --deep also decodes every ready clip in every quality from its first to its last picture
import { execFileSync } from "node:child_process";
import { writeFileSync, mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { brokenOff, docker, inside, inStorage, must, say, sql, wholeAtTheEdge } from "./mischief-tools.mjs";

let wrong = 0;
const bad = (what) => (wrong++, say("WRONG", what));
const deep = process.argv.includes("--deep");

const clips = sql("SELECT id, maker, status, title, size_bytes, coalesce(refusal_reason, ''), coalesce(length_seconds, 0), extract(epoch FROM now() - changed_at)::int, coalesce(published->>'bytes', '0') FROM clips ORDER BY created_at")
  .map(([id, maker, status, title, size, reason, length, age, bytes]) => ({ id, maker, status, title, size: Number(size), reason, length: Number(length), age: Number(age), bytes: Number(bytes) }));
const count = {};
for (const c of clips) count[c.status] = (count[c.status] ?? 0) + 1;
say(`clips: ${JSON.stringify(count)}`);
for (const c of clips.filter((c) => ["opening", "finishing", "uploaded", "processing"].includes(c.status))) bad(`${c.status} for ${c.age} s: ${c.id} ${c.title}`);
for (const c of clips.filter((c) => c.status === "unfinished")) say(`     unfinished for ${c.age} s: ${c.id} ${c.title}`);
for (const c of clips.filter((c) => c.status === "refused")) say(`     refused: ${c.reason.padEnd(18)} ${c.title}`);

const byClip = (prefix) => {
  const all = new Map();
  for (const { key, bytes } of inStorage(prefix)) {
    const [, id, ...rest] = key.split("/");
    if (!all.has(id)) all.set(id, new Map());
    all.get(id).set(rest.join("/"), bytes);
  }
  return all;
};
const work = byClip("work/"), media = byClip("media/"), uploads = byClip("uploads/");
for (const [id, files] of work) bad(`work files left: ${files.size} of ${id} (${clips.find((c) => c.id === id)?.status ?? "no such clip"})`);
const ready = clips.filter((c) => c.status === "ready");
for (const id of media.keys()) if (!ready.some((c) => c.id === id)) bad(`published files of a clip that isn't ready: ${id} (${clips.find((c) => c.id === id)?.status ?? "no such clip"})`);
for (const id of uploads.keys()) if (!clips.some((c) => c.id === id && !["unfinished", "discarded", "opening"].includes(c.status))) bad(`an uploaded file without a finished clip: ${id}`);
for (const c of clips.filter((c) => ["ready", "refused"].includes(c.status))) if (uploads.get(c.id)?.get("") !== c.size) bad(`${c.id} ${c.title}: the original has ${uploads.get(c.id)?.get("")} of ${c.size} bytes`);

const folder = deep && mkdtempSync(`${tmpdir()}/benchreel-books-`);
for (const c of ready) {
  const files = media.get(c.id) ?? new Map();
  try {
    const whole = await wholeAtTheEdge("ines", c.id);                          // every file that a playlist names, or it throws
    const named = whole.lists.reduce((n, l) => n + 2 + (whole.media[l] ? 0 : 0), 0);
    const pieces = Object.fromEntries(whole.lists.map((l) => [l, [...files.keys()].filter((f) => f.startsWith(`${l}/`) && f.endsWith(".m4s")).length]));
    const pictures = whole.lists.filter((l) => l !== "sound");
    if (new Set(pictures.map((l) => pieces[l])).size !== 1) bad(`${c.id} ${c.title}: unequal pieces ${JSON.stringify(pieces)}`);
    const expected = whole.lists.reduce((n, l) => n + pieces[l], 0) + named + 2;             // and each list's playlist and init, the master and the still
    if (files.size !== expected) bad(`${c.id} ${c.title}: ${files.size} files in storage, ${expected} belong to it`);
    const sum = [...files.values()].reduce((a, b) => a + b, 0);
    if (Math.abs(sum - c.bytes) > 5000) bad(`${c.id} ${c.title}: ${sum} bytes in storage, ${c.bytes} on the books`);
    for (const l of whole.lists) if (Math.abs(whole.lengths[l] - c.length) > 0.15) bad(`${c.id} ${c.title}: ${l} is ${whole.lengths[l]} s of ${c.length}`);
    if (deep) for (const l of whole.lists) {
      const f = `${folder}/one.mp4`;
      writeFileSync(f, whole.media[l]);
      const out = execFileSync("sh", ["-c", `ffmpeg -hide_banner -v error -i "${f}" -f null - 2>&1 | head -5; ffprobe -v error -count_packets -show_entries stream=nb_read_packets,codec_type,duration -of csv=p=0 "${f}" 2>&1 | head -3`], { encoding: "utf8" }).trim().split("\n");
      if (out.length > 1) bad(`${c.id} ${c.title}: ${l} doesn't decode cleanly: ${out.slice(0, 2).join(" | ")}`);
    }
  } catch (e) {
    bad(`${c.id} ${c.title}: ${e.message}`);
  }
}
say(`${ready.length} ready clips put together from the edge${deep ? " and decoded" : ""}; ${brokenOff.count} files had to be asked for again, because the edge gave no answer`);

// What Redis has and Postgres hasn't: 0 five seconds after the last report.
const redis = (script) => inside("redis", `redis-cli --no-auth-warning ${script}`);
const unsaved = Number(redis("zcard positions:unsaved"));
if (unsaved) bad(`${unsaved} positions in Redis that Postgres hasn't got`);
const saved = sql("SELECT person, clip_id, viewing, ordering, position FROM positions");
let compared = 0;
for (const [person, clipId, viewing, order, position] of saved) {
  const there = redis(`hmget position:${clipId}:${person} viewing order position`).split("\n").map((v) => v.replace(/^\d+\) /, "").replaceAll('"', ""));
  if (!there[0]) continue;
  compared++;
  if (there[0] !== viewing || there[1] !== order || Math.abs(Number(there[2]) - Number(position)) > 0.001) bad(`position of ${person} in ${clipId}: Postgres ${viewing}/${order}/${position}, Redis ${there.join("/")}`);
  if (Number(position) > (clips.find((c) => c.id === clipId)?.length ?? 0) + 0.001) bad(`position of ${person} in ${clipId} is past its end`);
}
say(`${saved.length} positions in Postgres, ${compared} of them also in Redis and compared`);

const running = docker("exec", "showcase-youtube-temporal-1", "temporal", "workflow", "list", "--query", 'ExecutionStatus="Running"', "-o", "json");
const open = JSON.parse(running || "[]") ?? [];
if (open.length) bad(`${open.length} runs in Temporal are still going: ${open.map((r) => r.execution.workflowId).join(" ")}`);
const failed = JSON.parse(docker("exec", "showcase-youtube-temporal-1", "temporal", "workflow", "list", "--query", 'ExecutionStatus!="Running" AND ExecutionStatus!="Completed"', "-o", "json") || "[]") ?? [];
for (const r of failed) say(`     a run that ended as ${r.status}: ${r.execution.workflowId}`);
const disk = docker("exec", "showcase-youtube-processing-service-1", "sh", "-c", "ls -R /work | head -20; du -sk /work").split("\n");
say(`the work folder: ${disk.at(-1).split("\t")[0]} KB`);
if (Number(disk.at(-1).split("\t")[0]) > 100) bad(`files in the work folder: ${disk.join(" ")}`);
const parts = docker("exec", "showcase-youtube-rustfs-1", "sh", "-c", 'curl -sS --max-time 10 --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/clips?uploads"');
const unfinishedThere = [...parts.matchAll(/<Upload>.*?<Key>uploads\/(.*?)<\/Key>/gs)].map((m) => m[1]);
say(`${unfinishedThere.length} uploads open in storage`);
for (const id of unfinishedThere) if (clips.find((c) => c.id === id)?.status !== "unfinished") bad(`storage still holds parts of ${id}, which is ${clips.find((c) => c.id === id)?.status ?? "no clip"}`);
await must("mara", "GET", "/api/uploads");
say(wrong ? `${wrong} WRONG` : "the books are right");
process.exit(wrong ? 1 : 0);
