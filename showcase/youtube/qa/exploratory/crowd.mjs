// Both makers upload many clips at once while somebody watches; and files at the limits: close to 500 MB, and ten minutes long.
//
//   node exploratory/crowd.mjs many            12 clips at once, with a watcher who needs a piece every 4 s
//   node exploratory/crowd.mjs large           a file of just under 500 MB: time, work space, memory
//   node exploratory/crowd.mjs long            ten minutes, and a short clip of the other maker behind it
import { execFileSync } from "node:child_process";
import { readdirSync } from "node:fs";
import { docker, ended, ff, inStorage, made, must, say, sleep, sql, until, upload, clip, ask } from "./mischief-tools.mjs";

const folder = `${import.meta.dirname}/../files`;
const file = (n) => `${folder}/${readdirSync(folder).find((f) => f.startsWith(n))}`;
const took = (id) => Number(sql(`SELECT round(extract(epoch FROM coalesce(ready_at, changed_at) - uploaded_at)::numeric, 1) FROM clips WHERE id = '${id}'`)[0][0]);
let wrong = 0;

/** The most that the work folder, the temporary files in storage and the service's memory held meanwhile. */
function watchSpace(id) {
  const most = { work: 0, anon: 0, ffmpegs: 0, storageWork: 0 };
  let going = true;
  const loop = (async () => {
    while (going) {
      try {
        const [work, anon, n] = docker("exec", "showcase-youtube-processing-service-1", "sh", "-c", "du -sk /work | cut -f1; grep '^anon ' /sys/fs/cgroup/memory.stat | cut -d' ' -f2; grep -l ffmpeg /proc/[0-9]*/comm 2>/dev/null | wc -l; true").split("\n").map(Number);
        most.work = Math.max(most.work, work / 1024);
        most.anon = Math.max(most.anon, anon / 2 ** 20);
        most.ffmpegs = Math.max(most.ffmpegs, n || 0);
        if (id) most.storageWork = Math.max(most.storageWork, inStorage(`work/${id()}/`).reduce((s, f) => s + f.bytes, 0) / 2 ** 20);
      } catch { /* the next look */ }
      await sleep(500);
    }
  })();
  return async () => {
    going = false;
    await loop;
    return `at most: work folder ${most.work.toFixed(0)} MiB, work files in storage ${most.storageWork.toFixed(0)} MiB, memory without the file cache ${most.anon.toFixed(0)} MiB`;
  };
}

/** Somebody who watches: needs a piece every 4 s and begins with 20 s in hand; says how late each piece came. */
async function watcher(ms) {
  const [[id]] = sql("SELECT id FROM clips WHERE status = 'ready' AND length_seconds >= 89 ORDER BY ready_at DESC LIMIT 1");
  const slow = { api: 0, piece: 0, bad: 0, pieces: 0 };
  const end = Date.now() + ms();
  const { viewing } = await must("ines", "POST", `/api/clips/${id}/viewings`);
  for (let n = 0; Date.now() < end && ms() > 0; n++) {
    const a = await ask("ines", "PUT", `/api/clips/${id}/position`, { viewing, order: n + 1, position: (n * 4) % 85 });
    const w = await ask("ines", "GET", `/api/clips/${id}/watch`);
    if (a.status !== 200 || w.status !== 200) slow.bad++;
    slow.api = Math.max(slow.api, a.ms, w.ms);
    const began = Date.now();
    const r = await fetch(w.json.playlistUrl.replace("master.m3u8", `720p/${String(n % 22).padStart(5, "0")}.m4s`)).catch(() => null);
    await r?.arrayBuffer();
    if (r?.status !== 200) slow.bad++;
    slow.pieces++;
    slow.piece = Math.max(slow.piece, Date.now() - began);
    await sleep(Math.max(0, 1000 - (Date.now() - began)));
  }
  return slow;
}

const what = process.argv[2];
if (what === "many") {
  const space = watchSpace();
  let going = true;
  const eyes = watcher(() => (going ? 600_000 : 0));
  const kinds = [["twelve-", 12], ["upright-", 8], ["other-", 12], ["twelve-", 12], ["upright-", 8], ["sixty-", 60]];
  const all = await Promise.all(["mara", "tomas"].flatMap((who) => kinds.map(async ([n, s], i) => ({ who, n: `${n} ${i + 1}`, seconds: s, id: await upload(who, file(n), `QA crowd ${who} ${i + 1}, ${s} s`, { patience: 240 }) }))));
  say(`12 uploaded (each maker may have 3 unfinished at a time)`);
  for (const c of all) {
    const e = await ended(c.who, c.id, 600);
    if (e.status !== "ready" || e.processing.pieces.tries !== e.processing.pieces.total) (wrong++, say(`WRONG ${c.who} ${c.n}: ${e.status} ${e.refusal?.reason ?? ""} ${e.processing.pieces?.tries}/${e.processing.pieces?.total}`));
  }
  going = false;
  say(`seconds from the end of the upload to ready: ${all.map((c) => `${c.seconds} s: ${took(c.id)}`).join(", ")}`);
  say(`the watcher: ${JSON.stringify(await eyes)} (slowest answers in ms)`);
  say(await space());
} else if (what === "large") {
  // Just under 500 MiB: 100 s of noise at 40 Mbit/s.
  const path = made("large.mp4", (f) => ff("-f", "lavfi", "-i", "testsrc2=s=1920x1080:r=30:d=100", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=100", "-vf", "noise=alls=80:allf=t,format=yuv420p",
    "-c:v", "libx264", "-preset", "ultrafast", "-b:v", "40500k", "-minrate", "40500k", "-maxrate", "40500k", "-bufsize", "40M", "-x264-params", "nal-hrd=cbr", "-g", "60", "-c:a", "aac", f));
  const bytes = Number(execFileSync("stat", ["-f", "%z", path], { encoding: "utf8" }));
  say(`${(bytes / 1048576).toFixed(1)} MiB of the 500 that are allowed`);
  let id = "none";
  const space = watchSpace(() => id);
  const began = Date.now();
  id = await upload("mara", path, "QA large: nearly 500 MB");
  say(`uploaded in ${((Date.now() - began) / 1000).toFixed(1)} s`);
  const e = await ended("mara", id, 900);
  say(`${e.status} ${e.refusal?.reason ?? ""} after ${took(id)} s: ${e.processing.steps.map((s) => `${s.step} ${s.startedAt && s.endedAt ? ((Date.parse(s.endedAt) - Date.parse(s.startedAt)) / 1000).toFixed(1) : "–"} s`).join(", ")}; ${e.processing.pieces?.tries} tries for ${e.processing.pieces?.total}`);
  say(await space());
  if (e.status !== "ready") wrong++;
} else if (what === "long") {
  const path = made("ten-minutes.mp4", (f) => ff("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=25:d=600", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=600", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "30", "-pix_fmt", "yuv420p", "-g", "100", "-c:a", "aac", f));
  let id = "none";
  const space = watchSpace(() => id);
  id = await upload("mara", path, "QA long: ten minutes");
  await until("its pieces are being made", 120, async () => (await ask("mara", "GET", `/api/clips/${id}/steps`)).json?.pieces?.done > 5);
  const short = await upload("tomas", file("twelve-"), "QA long: twelve seconds behind it");
  const s = await ended("tomas", short, 300);
  say(`a clip of 12 s of the other maker, meanwhile: ${s.status} after ${took(short)} s`);
  const e = await ended("mara", id, 900);
  const { lengthSeconds } = await clip("mara", id);
  say(`${e.status} ${e.refusal?.reason ?? ""} after ${took(id)} s, ${lengthSeconds} s long, ${e.processing.pieces?.tries} tries for ${e.processing.pieces?.total}; ${await space()}`);
  if (e.status !== "ready" || Math.abs(lengthSeconds - 600) > 0.5) wrong++;
} else throw new Error("many, large or long");
process.exit(wrong ? 1 : 0);
