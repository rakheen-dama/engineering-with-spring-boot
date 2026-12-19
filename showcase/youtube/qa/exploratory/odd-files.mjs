// Clips as phones, screen recorders and bad cables make them. Each is uploaded; a ready one is put together again from the edge and
// compared with its source: length, number of pictures, sound, size, which way is up.
//
//   node exploratory/odd-files.mjs [name …]        the app must be up; nothing else running
import { execFileSync } from "node:child_process";
import { readFileSync, statSync, writeFileSync, openSync, writeSync, closeSync, copyFileSync } from "node:fs";
import { clip, ended, ff, made, must, probe, say, upload, wholeAtTheEdge, FILES } from "./mischief-tools.mjs";

const X = ["-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p"];
const tone = (d, extra = []) => ["-f", "lavfi", "-i", `sine=frequency=440:sample_rate=48000:duration=${d}`, ...extra];
const pattern = (d, size = "1280x720", rate = 25) => ["-f", "lavfi", "-i", `testsrc2=s=${size}:r=${rate}:d=${d}`];
/** Overwrites `length` bytes in the middle of a copy with noise, the same at every run. */
const spoil = (from, to, at, length) => {
  copyFileSync(from, to);
  const noise = Buffer.alloc(length);
  let x = 7;                                                     // xorshift32
  for (let i = 0; i < length; i++) (x ^= x << 13), (x ^= x >>> 17), (x ^= x << 5), (noise[i] = x >>> 24);
  const fd = openSync(to, "r+");
  writeSync(fd, noise, 0, length, Math.floor(statSync(to).size * at));
  closeSync(fd);
};
/** `pictures` at `rate`, an odd number, only the last of them with a large white box; the sound goes on for 9 s after it. */
const held = (rate, pictures) => [(f) => ff("-f", "lavfi", "-i", `testsrc2=s=1280x720:r=${rate}`, ...tone(pictures / rate + 9),
  "-vf", `drawbox=x=200:y=100:w=800:h=500:color=white:t=fill:enable='eq(n,${pictures - 1})',trim=end_frame=${pictures}`, ...X, "-crf", "12", "-c:a", "aac", "-map", "0:v", "-map", "1:a", f),
  { seconds: pictures / rate + 9, sound: true, held: { rate: rate / 2, last: (pictures - 1) / rate } }];
/** How alike every picture of `file` and the source's last one are (PSNR, dB): the same one is over 25, its neighbour without the box under 12. */
const likeTheLast = (file, source, size) => execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-i", file, "-sseof", "-30", "-i", source, "-lavfi",
  `[1:v]reverse,trim=end_frame=1,setpts=0,loop=-1:1:0,fps=30,scale=${size},setsar=1,format=yuv420p[last];[0:v]setpts=N/30/TB,fps=30,format=yuv420p[all];[all][last]psnr=stats_file=-:shortest=1`,
  "-f", "null", "-"], { encoding: "utf8", maxBuffer: 1 << 26 }).split("\n").filter(Boolean).map((l) => Number(/psnr_y:(\S+)/.exec(l)[1].replace("inf", "99")));
const good = () => made("good-20s.mp4", (f) => ff(...pattern(20), ...tone(20), ...X, "-g", "50", "-c:a", "aac", "-shortest", "-movflags", "+faststart", f));

// name: [how it is made, what must come of it]: seconds and sound of the published clip, or the reasons that fit
const files = {
  // A phone: 30 pictures a second, more or less, lying on its side with a flag that says so, 0.4 s of picture before the sound.
  "phone": [(f) => {
    const flat = made("phone-flat.mp4", (g) => ff(...pattern(21, "1920x1080", 30), "-itsoffset", "0.4", ...tone(20.6),
      "-vf", "select='not(eq(mod(n,7),3)+eq(mod(n,31),5))'", "-fps_mode", "vfr", ...X, "-b:v", "6M", "-g", "30", "-c:a", "aac", "-ac", "1", "-map", "0:v", "-map", "1:a", g));
    ff("-display_rotation", "90", "-i", flat, "-c", "copy", f);
  }, { seconds: 21, sound: true, upright: true }],
  "no-sound": [(f) => ff(...pattern(9), ...X, f), { seconds: 9, sound: false }],
  "half-a-second": [(f) => ff(...pattern(0.48), ...tone(0.48), ...X, "-c:a", "aac", f), { seconds: 0.48, sound: true }],
  "one-frame": [(f) => ff(...pattern(0.04), "-frames:v", "1", ...X, f), { seconds: 0.04, sound: false }],
  "a-photo.jpg": [(f) => ff(...pattern(1), "-frames:v", "1", "-update", "1", f), { reasons: ["not-a-video", "no-picture"] }],
  "a-photo-as-mp4": [(f) => { ff(...pattern(1), "-frames:v", "1", "-f", "mjpeg", f); }, { reasons: ["not-a-video", "no-picture"] }],
  "only-sound": [(f) => ff(...tone(10), "-c:a", "aac", f), { reasons: ["no-picture"] }],
  // Screen recordings and slide shows: no new picture while nothing changes, but the sound goes on.
  "slides": [(f) => ff("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=1/5:d=20", ...tone(20), ...X, "-c:a", "aac", "-map", "0:v", "-map", "1:a", f), { seconds: 20, sound: true }],
  "still-at-the-end": [(f) => ff(...pattern(20), ...tone(20), "-vf", "select='lt(t,8)'", "-fps_mode", "vfr", ...X, "-c:a", "aac", "-map", "0:v", "-map", "1:a", f), { seconds: 20, sound: true }],
  "one-picture-and-a-talk": [(f) => {
    const picture = made("one-picture.mp4", (g) => ff(...pattern(0.04), ...X, g));
    ff("-i", picture, ...tone(30), "-c:v", "copy", "-c:a", "aac", "-map", "0:v", "-map", "1:a", f);
  }, { seconds: 30, sound: true }],
  "sound-starts-late": [(f) => ff(...pattern(16), "-itsoffset", "6", ...tone(10), ...X, "-c:a", "aac", "-map", "0:v", "-map", "1:a", f), { seconds: 16, sound: true }],
  "60-a-second": [(f) => ff(...pattern(10, "1920x1080", 60), ...tone(10), ...X, "-c:a", "aac", f), { seconds: 10, sound: true }],
  // More pictures a second than are published, an odd number of them, and then only sound: pieces that begin after the last picture have to show it.
  "held-50": held(50, 301), "held-60": held(60, 301), "held-50-from-1s": held(50, 51), "held-60-from-1s": held(60, 61),
  "webm-from-a-browser": [(f) => ff(...pattern(10, "640x480", 30), ...tone(10), "-c:v", "libvpx", "-b:v", "1M", "-deadline", "realtime", "-c:a", "libopus", "-f", "webm", "-live", "1", f), { seconds: 10, sound: true }],
  // Damaged, though it begins well.
  "cut-off": [(f) => writeFileSync(f, readFileSync(good()).subarray(0, Math.floor(statSync(good()).size * 0.55))), { seconds: 20, sound: true, reasons: ["damaged"], shorter: true }],
  "no-index": [(f) => {
    const late = made("index-at-the-end.mp4", (g) => ff("-i", good(), "-c", "copy", g));
    writeFileSync(f, readFileSync(late).subarray(0, Math.floor(statSync(late).size * 0.9)));
  }, { reasons: ["not-a-video", "damaged"] }],
  "noise-in-the-middle": [(f) => spoil(good(), f, 0.5, 300_000), { seconds: 20, sound: true, reasons: ["damaged"] }],
  "noise-to-the-end": [(f) => spoil(good(), f, 0.5, Math.floor(statSync(good()).size * 0.49)), { seconds: 20, sound: true, reasons: ["damaged"] }],
};

const wanted = process.argv.slice(2);
const names = Object.keys(files).filter((n) => !wanted.length || wanted.includes(n));
const paths = Object.fromEntries(names.map((n) => [n, made(n.includes(".") ? n : `${n}.${/webm/.test(n) ? "webm" : "mp4"}`, files[n][0])]));
let failed = 0;
const makers = ["mara", "tomas"];
const ids = {};
for (let i = 0; i < names.length; i += 4)
  await Promise.all(names.slice(i, i + 4).map(async (n, j) => {
    const who = makers[j % 2];
    ids[n] = { who, id: await upload(who, paths[n], `QA odd: ${n}`).catch((e) => ((ids[`${n} broke`] = e.message), null)) };
  }));

for (const n of names) {
  const problems = [], notes = [];
  const { who, id } = ids[n];
  let c = null;
  try {
    if (!id) throw new Error(ids[`${n} broke`]);
    c = await ended(who, id, 300);
    await look(n, who, id, c, files[n][1], problems, notes);
  } catch (e) {
    problems.push(`it broke off: ${e.message.slice(0, 300)}`);
  }
  if (problems.length) failed++;
  say(`${problems.length ? "WRONG" : "ok   "} ${n.padEnd(22)} ${c?.status ?? "-"}${c?.refusal ? ` (${c.refusal.reason})` : ""} ${[...problems.map((p) => `WRONG: ${p}`), ...notes].join("; ")}  ${id}`);
}
say(failed ? `${failed} of ${names.length} WRONG` : `all ${names.length} as they should be`);
process.exit(failed ? 1 : 0);

async function look(n, who, id, c, expected, problems, notes) {
  if (c.status === "refused") {
    if (!expected.reasons?.includes(c.refusal.reason)) problems.push("refused, though it is fine, or for another reason");
    if ((await must(who, "GET", `/api/clips/${id}`)).stillUrl) problems.push("a refused clip has a still");
    return;
  }
  if (!expected.seconds) return void problems.push("ready, though it isn't a video");
  const whole = await wholeAtTheEdge(who, id);
  const { lengthSeconds, sound, qualities } = whole.watch;
  notes.push(`${lengthSeconds} s`);
  if (Math.abs(lengthSeconds - expected.seconds) > 0.5 && !expected.shorter) problems.push(`${lengthSeconds} s long instead of ${expected.seconds} s`);
  if (sound !== expected.sound) problems.push(`sound: ${sound}`);
  if (expected.upright && qualities[0].width >= qualities[0].height) problems.push("it lies on its side");
  if (!whole.lists.some((l) => l !== "sound") || whole.lists.includes("sound") !== sound) problems.push(`its lists: ${whole.lists}`);
  for (const list of whole.lists) {
    const f = `${FILES}/out-${n}-${list}.mp4`;
    writeFileSync(f, whole.media[list]);
    if (Math.abs(whole.lengths[list] - lengthSeconds) > 0.12) problems.push(`${list}: its playlist has ${whole.lengths[list].toFixed(2)} s of ${lengthSeconds}`);
    const s = JSON.parse(probe(f, "stream=nb_read_packets,width,height,avg_frame_rate", "-count_packets")).streams[0];
    if (!s) { problems.push(`${list}: nothing in it`); continue; }
    if (list === "sound") continue;
    const pictures = Number(s.nb_read_packets);
    if (expected.held) heldTo(n, list, f, s, pictures, lengthSeconds, expected.held, problems, notes);
    if (list === whole.lists[0]) notes.push(`${s.width}x${s.height}, ${pictures} pictures (${s.avg_frame_rate})`);
  }
  const file = `${FILES}/out-${n}-still.jpg`;
  writeFileSync(file, whole.still);
  const still = whole.still.length ? JSON.parse(probe(file, "stream=width,height")).streams[0] : null;
  if (still?.width !== qualities[0].width || still?.height !== qualities[0].height) return void problems.push(`its still is empty or has another size (${whole.still.length} bytes)`);
  if (expected.held) {
    const [like] = likeTheLast(file, paths[n], `${still.width}:${still.height}`);
    const shows = Math.floor(Math.ceil(lengthSeconds / 4) / 3) * 4 > expected.held.last;   // the still is from the piece a third of the way in
    if (shows !== like > 25) problems.push("its still shows the wrong picture");
    notes.push(`still ${whole.still.length} bytes, ${like.toFixed(0)} dB${shows ? ", the last picture" : ""}`);
  }
}

/** Every picture after the source's last one has to show that one, and none well before it. */
function heldTo(n, list, f, s, pictures, lengthSeconds, { rate, last }, problems, notes) {
  const at = Math.round(last * rate), alike = likeTheLast(f, paths[n], `${s.width}:${s.height}`);
  const before = Math.max(...alike.slice(0, at - 1)), after = alike.slice(at + 1), other = after.filter((x) => !(x > 25)).length;
  if (pictures !== Math.round(lengthSeconds * rate) || alike.length !== pictures) problems.push(`${list}: ${pictures} pictures, ${alike.length} decoded, for ${lengthSeconds} s at ${rate}`);
  if (other || !after.length) problems.push(`${list}: ${other} of ${after.length} pictures after the last one don't show it`);
  if (before > 20) problems.push(`${list}: the last picture is shown before its time`);
  notes.push(`${list}: ${after.length} pictures after ${last.toFixed(2)} s, ${after.length - other} show it (${Math.min(...after).toFixed(0)} dB; before it at most ${before.toFixed(0)})`);
}
