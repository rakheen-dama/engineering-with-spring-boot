import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, openSync, closeSync, readFileSync, readSync, renameSync, statSync, writeFileSync } from "node:fs";
import { basename, join } from "node:path";
import { promisify } from "node:util";
import { INSIDE } from "./env";

// The files the journeys upload, made with ffmpeg and kept in files/ (git-ignored). A file's name carries a hash of its
// recipe, so a changed recipe makes a new one; every use checks that the file is what the journey needs.

const run = promisify(execFile);
const dir = join(import.meta.dirname, "..", "files");
export const MIB = 1024 * 1024;
export const PART = 5 * MIB;
export const partsOf = (bytes: number) => Math.ceil(bytes / PART);

export interface TestFile {
  path: string;
  bytes: number;
  fingerprint: string;
}
export interface Clip extends TestFile {
  seconds: number;
  width: number;
  height: number;
}

/** contracts/storage.md, "The fingerprint". */
export function fingerprint(path: string): string {
  const size = statSync(path).size;
  const take = Math.min(size, MIB);
  const [first, last] = [Buffer.alloc(take), Buffer.alloc(take)];
  const file = openSync(path, "r");
  try {
    readSync(file, first, 0, take, 0);
    readSync(file, last, 0, take, size - take);
  } finally {
    closeSync(file);
  }
  return createHash("sha256").update(`${size}\n`).update(first).update(last).digest("hex");
}

const described = (path: string): TestFile => ({ path, bytes: statSync(path).size, fingerprint: fingerprint(path) });

/** Makes the file once: written beside its final name, so that one that was interrupted isn't taken for finished. */
async function kept(name: string, recipe: string, make: (path: string) => Promise<unknown> | unknown): Promise<string> {
  const path = join(dir, `${name}-${createHash("sha256").update(recipe).digest("hex").slice(0, 8)}.mp4`);
  if (existsSync(path)) return path;
  mkdirSync(dir, { recursive: true });
  const unfinished = join(dir, `unfinished-${process.pid}-${basename(path)}`);
  await make(unfinished);
  renameSync(unfinished, path);
  return path;
}

const ffmpeg = (name: string, args: string[]) =>
  kept(name, args.join(" "), (path) => run("ffmpeg", ["-v", "error", "-nostdin", "-y", ...args, path], { maxBuffer: 16 * MIB }));

/** What ffprobe says about the picture; `keyframes` are their times. */
export async function probe(path: string) {
  const { stdout } = await run("ffprobe", ["-v", "error", "-of", "json", "-show_entries",
    "stream=codec_type,codec_name,width,height,avg_frame_rate,duration:format=format_name,duration", path]);
  const found = JSON.parse(stdout);
  const video = found.streams.find((s: any) => s.codec_type === "video");
  const sound = found.streams.find((s: any) => s.codec_type === "audio");
  return {
    seconds: Number(video?.duration ?? found.format.duration), width: Number(video?.width), height: Number(video?.height),
    rate: video?.avg_frame_rate as string | undefined, codec: video?.codec_name as string | undefined, sound: sound?.codec_name as string | undefined,
  };
}

export async function keyframes(path: string): Promise<number[]> {
  const { stdout } = await run("ffprobe", ["-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time,flags", "-of", "csv=p=0", path], { maxBuffer: 16 * MIB });
  return stdout.split("\n").filter((l) => /,K/.test(l)).map((l) => Number(l.split(",")[0])).sort((a, b) => a - b);
}

async function clip(path: string, expected: { seconds: number; width?: number; height?: number }): Promise<Clip> {
  const { seconds, width, height } = await probe(path);
  const wanted = { width: 1280, height: 720, ...expected };
  if (Math.abs(seconds - wanted.seconds) > 0.05 || width !== wanted.width || height !== wanted.height)
    throw new Error(`${path} is ${seconds} s of ${width}x${height}, not ${JSON.stringify(wanted)}: move it away, and it is made again`);
  return { ...described(path), seconds, width, height };
}

/** ACCEPTANCE.md: 1280x720 at 25 pictures a second, a keyframe every 2 s, and a tone. */
const picture = ["-c:v", "libx264", "-preset", "veryfast", "-threads", "4", "-pix_fmt", "yuv420p", "-g", "50", "-keyint_min", "50", "-sc_threshold", "0"];
const usual = (seconds: number, { source = "testsrc2", size = "1280x720", tone = TONE, extra = [] as string[] } = {}) => [
  "-f", "lavfi", "-i", `${source}=s=${size}:r=25:d=${seconds}`, "-f", "lavfi", "-i", `sine=frequency=${tone}:sample_rate=48000:duration=${seconds}`,
  ...extra, ...picture, "-c:a", "aac", "-b:a", "128k", "-shortest",
];
/** The tone's pitch, so that a journey can tell the clip's own sound from any other. */
export const TONE = 440;

export const twelveSeconds = async () => clip(await ffmpeg("twelve", usual(12)), { seconds: 12 });
export const sixtySeconds = async () => clip(await ffmpeg("sixty", usual(60)), { seconds: 60 });
/** With a white edge all around: black bars, put there by anybody, are easy to see beside it. */
export const upright = async () =>
  clip(await ffmpeg("upright", usual(8, { size: "720x1280", extra: ["-vf", "drawbox=x=0:y=0:w=iw:h=ih:color=white:t=32"] })), { seconds: 8, width: 720, height: 1280 });

/** Clip A, exactly as docs-media.md ("Risk 4") makes it: so much noise that its 480p doesn't fit into 1.2 Mbit/s. */
export const clipA = async () =>
  clip(await ffmpeg("clip-a", [
    "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=25:d=90", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=90",
    "-vf", "noise=alls=60:allf=t,format=yuv420p", "-c:v", "libx264", "-preset", "veryfast", "-b:v", "8M", "-maxrate", "8M", "-bufsize", "8M",
    "-g", "50", "-keyint_min", "50", "-sc_threshold", "0", "-c:a", "aac", "-b:a", "160k", "-shortest",
  ]), { seconds: 90 });

const FORTY = 40_000_000;
/** A 12 s clip of exactly 40,000,000 bytes: the rest is a `free` box, which MP4 readers skip. */
async function padded(name: string, source: string): Promise<Clip> {
  const from = await clip(source, { seconds: 12 });
  const path = await kept(name, `${basename(source)} padded with free to ${FORTY}`, (to) => {
    const box = Buffer.alloc(FORTY - from.bytes);
    for (let i = 8; i < box.length; i++) box[i] = (i * 31 + (i >> 16)) % 251;
    box.writeUInt32BE(box.length, 0);
    box.write("free", 4, "latin1");
    writeFileSync(to, Buffer.concat([readFileSync(source), box]));
  });
  const made = await clip(path, { seconds: 12 });
  if (made.bytes !== FORTY || partsOf(made.bytes) !== 8) throw new Error(`${path} has ${made.bytes} bytes`);
  return made;
}
export async function fortyMegabytes(): Promise<{ right: Clip; other: Clip }> {
  const [one, two] = [(await twelveSeconds()).path, await ffmpeg("other", usual(12, { source: "smptehdbars", tone: 880 }))];
  const [right, other] = [await padded("forty-megabytes", one), await padded("forty-other", two)];
  if (right.bytes !== other.bytes || right.fingerprint === other.fingerprint) throw new Error("the two files of 40 MB must have one size and two fingerprints");
  return { right, other };
}

/** The address the playlist names. Nobody shows a token there, so video-service would count a 401. */
export const PLAYLIST_ADDRESS = `${INSIDE.videoService}/internal/from-playlist.ts`;

/** J8: what each file is, and what it is refused for. All are named .mp4. */
export async function badFiles() {
  const text = await kept("a-text", "v1", (path) => writeFileSync(path, "This is a text, not a film.\n".repeat(400)));
  // The address first: a reader that follows playlists stops at the first piece it can't read, and /etc/passwd is none.
  const playlist = await kept("a-playlist", `v2 ${PLAYLIST_ADDRESS}`, (path) =>
    writeFileSync(path, `#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n${PLAYLIST_ADDRESS}\n#EXTINF:4,\nfile:///etc/passwd\n#EXT-X-ENDLIST\n`));
  const long = await ffmpeg("eleven-minutes", ["-f", "lavfi", "-i", "testsrc2=s=1280x720:r=1:d=660", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=660",
    "-c:v", "libx264", "-preset", "ultrafast", "-threads", "4", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k"]);
  const large = await ffmpeg("four-thousand-wide", ["-f", "lavfi", "-i", "testsrc2=s=4000x3000:r=5:d=3", "-c:v", "libx264", "-preset", "ultrafast", "-threads", "4", "-pix_fmt", "yuv420p"]);
  await clip(long, { seconds: 660 });
  await clip(large, { seconds: 3, width: 4000, height: 3000 });
  return [
    { name: "a text file", file: described(text), reason: "not-a-video", text: "This isn't a video we can read." },
    { name: "a playlist", file: described(playlist), reason: "not-a-video", text: "This isn't a video we can read." },
    { name: "a video of 11 minutes", file: described(long), reason: "too-long", text: "This is longer than 10 minutes." },
    { name: "a video of 4000x3000", file: described(large), reason: "picture-too-large", text: "The picture is larger than 1920 × 1080." },
  ];
}
