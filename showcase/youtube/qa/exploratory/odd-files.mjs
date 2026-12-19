// Clips as phones, screen recorders and bad cables make them. Each is uploaded; a ready one is put together again from the edge and
// compared with its source: length, number of pictures, sound, size, which way is up.
//
//   node exploratory/odd-files.mjs [name …]        the app must be up; nothing else running
import { readFileSync, statSync, writeFileSync, openSync, writeSync, closeSync, copyFileSync } from "node:fs";
import { clip, ended, ff, made, must, probe, say, upload, wholeAtTheEdge, FILES } from "./mischief-tools.mjs";

const X = ["-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p"];
const tone = (d, extra = []) => ["-f", "lavfi", "-i", `sine=frequency=440:sample_rate=48000:duration=${d}`, ...extra];
const pattern = (d, size = "1280x720", rate = 25) => ["-f", "lavfi", "-i", `testsrc2=s=${size}:r=${rate}:d=${d}`];
/** Overwrites `length` bytes in the middle of a copy with noise. */
const spoil = (from, to, at, length) => {
  copyFileSync(from, to);
  const fd = openSync(to, "r+");
  let seed = 7;
  writeSync(fd, Buffer.from({ length }, () => (seed = (seed * 1103515245 + 12345) & 0x7fffffff) >> 16 & 255), 0, length, Math.floor(statSync(to).size * at));
  closeSync(fd);
};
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
const paths = Object.fromEntries(names.map((n) => [n, made(n.includes(".") ? n : `${n}.${/webm/.test(n) ? "webm" : "mp4"}`, (f) => files[n][0](f.replace(/\.mp4$/, ".mp4")))]));
let wrong = 0;
const makers = ["mara", "tomas"];
const ids = {};
for (let i = 0; i < names.length; i += 4)
  await Promise.all(names.slice(i, i + 4).map(async (n, j) => (ids[n] = { who: makers[j % 2], id: await upload(makers[j % 2], paths[n], `QA odd: ${n}`) })));

for (const n of names) {
  const { who, id } = ids[n], expected = files[n][1];
  const c = await ended(who, id, 300);
  const notes = [];
  if (c.status === "refused") {
    if (!expected.reasons?.includes(c.refusal.reason)) notes.push("REFUSED, though it is fine");
    const left = await must(who, "GET", `/api/clips/${id}`);
    if (left.stillUrl) notes.push("a refused clip has a still");
  } else if (!expected.seconds) notes.push("READY, though it isn't a video");
  else {
    const whole = await wholeAtTheEdge(who, id);
    if (Math.abs(whole.watch.lengthSeconds - expected.seconds) > 0.5 && !expected.shorter) notes.push(`LENGTH ${whole.watch.lengthSeconds} s instead of ${expected.seconds} s`);
    if (whole.watch.sound !== expected.sound) notes.push(`SOUND ${whole.watch.sound}`);
    if (expected.upright && whole.watch.qualities[0].width >= whole.watch.qualities[0].height) notes.push("LIES on its side");
    for (const list of whole.lists) {
      const f = `${FILES}/out-${n}-${list}.mp4`;
      writeFileSync(f, whole.media[list]);
      if (Math.abs(whole.lengths[list] - whole.watch.lengthSeconds) > 0.12) notes.push(`${list}: its playlist has ${whole.lengths[list].toFixed(2)} s of ${whole.watch.lengthSeconds}`);
      const s = JSON.parse(probe(f, "stream=nb_read_packets,width,height,avg_frame_rate", "-count_packets")).streams[0];
      if (!s) notes.push(`${list}: nothing in it`);
      else if (list !== "sound") {
        const [a, b] = s.avg_frame_rate.split("/").map(Number);
        const rate = JSON.stringify(s.avg_frame_rate);
        const pictures = Number(s.nb_read_packets);
        if (list === whole.lists[0]) notes.push(`${s.width}x${s.height}, ${pictures} pictures (${rate})`);
      }
    }
    notes.push(`${whole.watch.lengthSeconds} s`);
  }
  if (notes.some((x) => /[A-Z]{4}/.test(x))) wrong++;
  say(`${n.padEnd(22)} ${c.status}${c.refusal ? ` (${c.refusal.reason})` : ""} ${notes.join("; ")}  ${id}`);
}
process.exit(wrong ? 1 : 0);
