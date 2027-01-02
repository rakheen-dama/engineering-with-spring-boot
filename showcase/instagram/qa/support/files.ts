import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { closeSync, existsSync, mkdirSync, openSync, readFileSync, readSync, renameSync, statSync, writeFileSync } from "node:fs";
import { basename, extname, join } from "node:path";
import { promisify } from "node:util";
import { createDeflate } from "node:zlib";
import { exif, xmp } from "./exif.ts";

// The files the journeys post, made with ffmpeg and kept in files/ (git-ignored), others for each journey. A file's name carries a hash of its
// recipe, so a changed recipe makes a new one.

const run = promisify(execFile);
const dir = join(import.meta.dirname, "..", "files");
export const MIB = 1024 * 1024;
export const PART = 5 * MIB;
export const partsOf = (bytes: number) => Math.ceil(bytes / PART);

export interface TestFile {
  path: string;
  kind: "photo" | "video";
  bytes: number;
  fingerprint: string;
}

/** contracts/media.md, "The fingerprint". */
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
const described = (path: string, kind: TestFile["kind"]): TestFile => ({ path, kind, bytes: statSync(path).size, fingerprint: fingerprint(path) });

/** Makes the file once: written beside its final name, so that one that was interrupted isn't taken for finished. */
async function kept(name: string, recipe: string, make: (path: string) => Promise<unknown> | unknown): Promise<string> {
  const end = extname(name);
  const path = join(dir, `${basename(name, end)}-${createHash("sha256").update(recipe).digest("hex").slice(0, 8)}${end}`);
  if (existsSync(path)) return path;
  mkdirSync(dir, { recursive: true });
  const unfinished = join(dir, `unfinished-${process.pid}-${basename(path)}`);
  await make(unfinished);
  renameSync(unfinished, path);
  return path;
}
const ffmpeg = (args: string[]) => run("ffmpeg", ["-v", "error", "-nostdin", "-y", ...args], { maxBuffer: 16 * MIB });
const byFfmpeg = (name: string, args: string[]) => kept(name, args.join(" "), (path) => ffmpeg([...args, path]));

/** What ffprobe says about a file. */
export async function probe(path: string) {
  const { stdout } = await run("ffprobe", ["-v", "error", "-of", "json", "-show_entries", "stream=codec_type,codec_name,width,height,avg_frame_rate,duration:format=duration", path]);
  const found = JSON.parse(stdout);
  const picture = found.streams.find((s: any) => s.codec_type === "video");
  const sound = found.streams.find((s: any) => s.codec_type === "audio");
  return { seconds: Number(picture?.duration ?? found.format.duration), width: Number(picture?.width), height: Number(picture?.height), rate: picture?.avg_frame_rate, codec: picture?.codec_name, sound: sound?.codec_name };
}

// ── Photos ──

/** Upright, every photo has one of these in each corner, a quarter of its width and height large. */
export const CORNERS = { topLeft: [255, 0, 0], topRight: [0, 160, 0], bottomLeft: [0, 0, 255], bottomRight: [255, 220, 0] } as const;
export type Corner = keyof typeof CORNERS;
const hex = (c: readonly number[]) => `0x${c.map((v) => v.toString(16).padStart(2, "0")).join("")}`;
const corners = ([["topLeft", 0, 0], ["topRight", 3, 0], ["bottomLeft", 0, 3], ["bottomRight", 3, 3]] as [Corner, number, number][])
  .map(([name, x, y]) => `drawbox=x=iw*${x}/4:y=ih*${y}/4:w=iw/4:h=ih/4:color=${hex(CORNERS[name])}:t=fill`).join(",");
/** How the upright picture is stored, so that this EXIF orientation puts it right again. */
const STORED: Record<number, string> = { 1: "null", 2: "hflip", 3: "hflip,vflip", 4: "vflip", 5: "transpose=0", 6: "transpose=2", 7: "transpose=3", 8: "transpose=1" };

/** Where the photos with EXIF data claim to have been taken, and the word to look for in what is published. */
export const PLACE = { lat: -34.0467, lng: 18.3561, name: "QA-HOUT-BAY-HARBOUR" };

/** A JPEG: width and height as it is looked at; `orientation` 5 to 8 stores it turned by a quarter. With EXIF and XMP data that say where it was taken. */
export async function photo(name: string, { width = 1200, height = 900, orientation = 1, seed = 1, metadata = true } = {}): Promise<TestFile> {
  const draw = ["-f", "lavfi", "-i", `testsrc2=s=${width}x${height}:r=1:d=1,hue=h=${(seed * 47) % 360},noise=alls=14:allf=u:all_seed=${seed}`, "-vf", `${corners},${STORED[orientation]}`, "-frames:v", "1", "-pix_fmt", "yuvj420p", "-q:v", "4", "-map_metadata", "-1"];
  const path = await kept(`${name}.jpg`, `v1 ${draw.join(" ")} ${orientation} ${metadata}`, async (to) => {
    await ffmpeg([...draw, "-f", "image2", to]);
    if (!metadata) return;
    const plain = readFileSync(to);
    writeFileSync(to, Buffer.concat([plain.subarray(0, 2), exif(orientation, PLACE), xmp(PLACE), plain.subarray(2)]));
  });
  return described(path, "photo");
}

/** J1: 4000 × 3000 as stored, upright only after a quarter turn. */
export const bigPhoto = () => photo("j1-big", { width: 3000, height: 4000, orientation: 6, seed: 11 });

/** Apple's format, made by macOS itself: ffmpeg writes none. */
export async function heic(): Promise<TestFile> {
  const from = (await photo("heic-source", { seed: 90 })).path;
  return described(await kept("apple.heic", "v1", (to) => run("sips", ["-s", "format", "heic", from, "--out", to])), "photo");
}

// ── Videos ──

/** 25 pictures a second and a tone. */
const film = (seconds: number, seed: number, { rate = 25, size = "1280x720", crf = 23 } = {}) => [
  "-f", "lavfi", "-i", `testsrc2=s=${size}:r=${rate}:d=${seconds},hue=h=${(seed * 47) % 360}`, "-f", "lavfi", "-i", `sine=frequency=${300 + seed * 20}:sample_rate=48000:duration=${seconds}`,
  "-c:v", "libx264", "-preset", "veryfast", "-crf", String(crf), "-threads", "2", "-pix_fmt", "yuv420p", "-g", String(rate * 2), "-c:a", "aac", "-b:a", "96k", "-shortest",
];
export const video = async (name: string, seconds: number, seed: number, more: Parameters<typeof film>[2] = {}) => described(await byFfmpeg(`${name}.mp4`, film(seconds, seed, more)), "video");

/** J3: 40 MB, so 8 parts. A short film; the rest is a `free` box, which readers of MP4 skip. */
export async function fortyMegabytes(name: string, seed: number): Promise<TestFile> {
  const size = 40_000_000;
  const from = (await video(`${name}-film`, 8, seed)).path;
  const path = await kept(`${name}.mp4`, `${basename(from)} padded to ${size}`, (to) => {
    const whole = readFileSync(from);
    const box = Buffer.alloc(size - whole.length);
    for (let i = 8; i < box.length; i++) box[i] = (i * 31 + (i >> 16)) % 251;
    box.writeUInt32BE(box.length, 0);
    box.write("free", 4, "latin1");
    writeFileSync(to, Buffer.concat([whole, box]));
  });
  return described(path, "video");
}

// ── Files that aren't what they claim (J8) ──

export const textAsPhoto = async () => described(await kept("j8-text.jpg", "v1", (to) => writeFileSync(to, "Dear diary, this is a text and not a photo.\n".repeat(200))), "photo");
export const threeMinutes = () => video("j8-three-minutes", 180, 81, { rate: 5, crf: 30 });

/** A PNG in one grey. Not made by ffmpeg, which refuses to touch a picture of this size ("Picture size 20000x20000 is invalid"). */
export async function hugePhoto(side = 20_000): Promise<TestFile> {
  const path = await kept("j8-huge.png", `v1 ${side}`, async (to) => {
    const deflate = createDeflate({ level: 9 });
    const packed: Buffer[] = [];
    deflate.on("data", (d) => packed.push(d));
    const ended = new Promise((ok, no) => deflate.on("end", ok).on("error", no));
    const row = Buffer.alloc(1 + side, 0x66); // eight bits of grey for each pixel
    row[0] = 0; // no filter
    for (let y = 0; y < side; y++) if (!deflate.write(row)) await new Promise((ok) => deflate.once("drain", ok));
    deflate.end();
    await ended;
    const header = Buffer.alloc(13);
    header.writeUInt32BE(side, 0);
    header.writeUInt32BE(side, 4);
    header.set([8, 0, 0, 0, 0], 8);
    writeFileSync(to, Buffer.concat([Buffer.from("89504e470d0a1a0a", "hex"), chunk("IHDR", header), chunk("IDAT", Buffer.concat(packed)), chunk("IEND", Buffer.alloc(0))]));
  });
  return described(path, "photo");
}
function chunk(type: string, data: Buffer): Buffer {
  const body = Buffer.concat([Buffer.from(type, "latin1"), data]);
  const whole = Buffer.alloc(body.length + 8);
  whole.writeUInt32BE(data.length, 0);
  body.copy(whole, 4);
  whole.writeUInt32BE(crc32(body), body.length + 4);
  return whole;
}
function crc32(data: Buffer): number {
  let crc = ~0;
  for (const byte of data) {
    crc ^= byte;
    for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
  }
  return ~crc >>> 0;
}

// ── Looking at a picture's pixels ──

/** The colours of the four corners, an eighth of the way in, as ffmpeg decodes the file without turning it. */
export async function cornersOf(path: string): Promise<Record<Corner, number[]>> {
  const { stdout } = await promisify(execFile)("ffmpeg", ["-v", "error", "-nostdin", "-noautorotate", "-i", path, "-frames:v", "1", "-vf", "scale=8:8:flags=area", "-pix_fmt", "rgb24", "-f", "rawvideo", "-"], { encoding: "buffer" });
  const at = (x: number, y: number) => [...stdout.subarray((y * 8 + x) * 3, (y * 8 + x) * 3 + 3)];
  return { topLeft: at(0, 0), topRight: at(7, 0), bottomLeft: at(0, 7), bottomRight: at(7, 7) };
}
const near = (a: readonly number[], b: readonly number[]) => a.every((v, i) => Math.abs(v - b[i]) <= 70);
/** What is where, in words: empty if every corner has its own colour. */
export const wrongCorners = (seen: Record<Corner, readonly number[]>): string[] =>
  (Object.keys(CORNERS) as Corner[]).filter((c) => !near(seen[c], CORNERS[c])).map((c) => `${c} is ${seen[c].join(",")}, which is ${(Object.keys(CORNERS) as Corner[]).find((other) => near(seen[c], CORNERS[other])) ?? "no corner's colour"}`);
