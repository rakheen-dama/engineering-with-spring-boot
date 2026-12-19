// A file that makes every ffmpeg large: the codec's own header in it is tens of megabytes of nothing, and each run keeps several copies.
// Alone each stays below its limit; three at once don't fit into the container. While such a clip is worked on, an honest maker uploads one of 12 s.
// How long does that one take, who was killed, and does the hungry clip ever end?
//
//   node exploratory/hungry.mjs [megabytes of header, default 70] [minutes to look at it, default 6] [how many hungry clips, default 1]
//   REFS=1: H.264 in 10 bit 4:4:4 with 16 reference pictures, so that the memory is held and not only touched
import { readdirSync, writeFileSync, readFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { ask, clip, docker, dockerLater, ended, ff, FILES, made, say, sleep, sql, upload } from "./mischief-tools.mjs";

const [mb, minutes, count] = [Number(process.argv[2] ?? 70), Number(process.argv[3] ?? 6), Number(process.argv[4] ?? 1)];
const honest = `${import.meta.dirname}/../files/${readdirSync(`${import.meta.dirname}/../files`).find((f) => f.startsWith("twelve-"))}`;

/** A Matroska file whose CodecPrivate is followed by `mb` megabytes of zeros; the sizes around it are put right. */
const file = made(`hungry-${process.env.REFS ? "refs" : "header"}-${mb}.mkv`, (path) => {
  const small = `${FILES}/hungry-source${process.env.REFS ? "-refs" : ""}.mkv`;
  ff("-f", "lavfi", "-i", "testsrc2=s=1920x1080:r=25:d=40", ...(process.env.REFS ? ["-c:v", "libx264", "-preset", "veryfast", "-crf", "30", "-x264-params", "ref=16:bframes=8:b-pyramid=normal:level=6.2", "-g", "50", "-pix_fmt", "yuv444p10le"] : ["-c:v", "mpeg4", "-q:v", "6", "-g", "50", "-pix_fmt", "yuv420p"]), "-f", "matroska", "-write_crc32", "0", "-cues_to_front", "0", "-live", "1", small);
  const data = readFileSync(small);
  const size = (at) => {
    let length = 1;
    while (!(data[at] & (0x80 >> (length - 1)))) length++;
    let value = BigInt(data[at] & (0xff >> length));
    for (let i = 1; i < length; i++) value = (value << 8n) | BigInt(data[at + i]);
    return { length, value: Number(value), unknown: value === (1n << BigInt(7 * length)) - 1n };
  };
  const big = (value) => {
    const b = Buffer.alloc(8);
    b.writeBigUInt64BE((1n << 56n) | BigInt(value));
    return b;
  };
  const find = (id, from) => data.indexOf(Buffer.from(id, "hex"), from);
  /** The child with this id, going from one to the next: the same bytes may stand anywhere else. */
  const child = (id, at) => {
    while (data.subarray(at, at + id.length / 2).toString("hex") !== id) {
      let own = 1;
      while (!(data[at] & (0x80 >> (own - 1)))) own++;
      const { length, value } = size(at + own);
      at += own + length + value;
    }
    return at;
  };
  const segment = find("18538067", 0), tracks = child("1654ae6b", segment + 4 + size(segment + 4).length);
  const entry = child("ae", tracks + 4 + size(tracks + 4).length), priv = child("63a2", entry + 1 + size(entry + 1).length);
  const p = size(priv + 2), e = size(entry + 1), t = size(tracks + 4), s = size(segment + 4);
  const start = priv + 2 + p.length;
  const header = Buffer.concat([data.subarray(start, start + p.value), Buffer.alloc(mb * 1_000_000)]);
  const newPriv = Buffer.concat([Buffer.from("63a2", "hex"), big(header.length), header]);
  const inEntry = Buffer.concat([data.subarray(entry + 1 + e.length, priv), newPriv, data.subarray(start + p.value, entry + 1 + e.length + e.value)]);
  const newEntry = Buffer.concat([Buffer.from("ae", "hex"), big(inEntry.length), inEntry]);
  const inTracks = Buffer.concat([data.subarray(tracks + 4 + t.length, entry), newEntry, data.subarray(entry + 1 + e.length + e.value, tracks + 4 + t.length + t.value)]);
  const newTracks = Buffer.concat([Buffer.from("1654ae6b", "hex"), big(inTracks.length), inTracks]);
  const rest = data.subarray(tracks + 4 + t.length + t.value);
  const inSegment = Buffer.concat([data.subarray(segment + 4 + s.length, tracks), newTracks, rest]);
  writeFileSync(path, Buffer.concat([data.subarray(0, segment), Buffer.from("18538067", "hex"), big(inSegment.length), inSegment]));
});
say(execFileSync("ffprobe", ["-v", "error", "-show_entries", "stream=codec_name,width,height,extradata_size:format=duration,size", "-of", "compact", file], { encoding: "utf8" }).trim().replaceAll("\n", "  "));

const alone = await upload("tomas", honest, "QA hungry: the honest clip, alone");
await ended("tomas", alone, 120);
const took = (id) => sql(`SELECT round(extract(epoch FROM ready_at - uploaded_at)::numeric, 1) FROM clips WHERE id = '${id}'`)[0][0];
say(`an honest clip of 12 s, alone: ready after ${took(alone)} s`);

const killed = () => Number(docker("exec", "showcase-youtube-processing-service-1", "sh", "-c", "grep '^oom_kill ' /sys/fs/cgroup/memory.events | cut -d' ' -f2"));
const before = killed();
let most = 0, looking = true;
const looks = (async () => {
  while (looking) {
    const anon = await dockerLater("exec", "showcase-youtube-processing-service-1", "sh", "-c", "grep '^anon ' /sys/fs/cgroup/memory.stat | cut -d' ' -f2").catch(() => 0);
    most = Math.max(most, Number(anon) / 2 ** 20);
    await sleep(200);
  }
})();
const began = Date.now();
const hungry = [];
for (let i = 0; i < count; i++) hungry.push(await upload("mara", file, `QA hungry: ${mb} MB of header, ${i + 1}`));
say(`${count} hungry: ${hungry.join(" ")}`);
const times = [];
let seen = "";
let honestId = null, honestAt = 0;
const until = Date.now() + minutes * 60_000;
while (Date.now() < until) {
  if (!honestId) (honestId = await upload("tomas", honest, "QA hungry: an honest clip, beside it")), (honestAt = Date.now());
  const h = await clip("tomas", honestId);
  if (["ready", "refused"].includes(h?.status)) {
    times.push(`${h.status}${h.refusal ? ` (${h.refusal.reason})` : ""} ${((Date.now() - honestAt) / 1000).toFixed(0)} s, ${h.processing?.pieces?.tries ?? "?"} tries`);
    say(`an honest one: ${times.at(-1)}; killed for memory so far: ${killed() - before}`);
    honestId = null;
  }
  const states = [];
  for (const id of hungry) {
    const c = await clip("mara", id);
    const s = c?.status === "processing" ? (await ask("mara", "GET", `/api/clips/${id}/steps`)).json : c?.processing;
    states.push(`${c?.status}${c?.refusal ? ` (${c.refusal.reason})` : ""} ${s?.steps?.find((x) => x.state === "running")?.step ?? ""} ${s?.pieces?.done ?? "-"}/${s?.pieces?.total ?? "-"}, ${s?.pieces?.tries ?? "-"} tries`);
  }
  if (states.join("; ") !== seen && (seen = states.join("; "))) say(`     hungry after ${((Date.now() - began) / 1000).toFixed(0)} s: ${seen}`);
  if (!seen.includes("processing") && !seen.includes("uploaded") && times.length > 1) break;
  await sleep(1000);
}
looking = false;
await looks;
say(`memory without the file cache, at most: ${most.toFixed(0)} of 1536 MiB`);
const state = docker("inspect", "-f", "{{.State.OOMKilled}} {{.RestartCount}} {{.State.StartedAt}}", "showcase-youtube-processing-service-1");
say(`killed for memory: ${killed() - before}; the container: OOMKilled, restarts, started ${state}`);
say(`honest clips beside it: ${times.join(" | ") || "NONE ended"}`);
