import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { promisify } from "node:util";
import { exif } from "../../support/exif.ts";
import { PLACE, probe } from "../../support/files.ts";

// What the fake makes of an uploaded file: real pictures and a real video, kept in files/fake/ by what they were made from.

const run = promisify(execFile);
const kept = join(import.meta.dirname, "..", "..", "files", "fake");
const ffmpeg = (...args: string[]) => run("ffmpeg", ["-v", "error", "-nostdin", "-y", ...args]);

export interface Made {
  files: Map<string, Buffer>;
  width: number;
  height: number;
  preview: string;
  pictures: { width: number; height: number }[];
  seconds: number;
}
export type Refusal = { reason: string; text: string };
const TEXTS: Record<string, string> = {
  "not-a-photo": "This isn't a photo we can read. JPEG, PNG and WebP work, without animation.",
  heic: "This photo is in Apple's HEIC format, which we can't read. Export it as JPEG, or set the iPhone's camera to \"Most Compatible\".",
  "picture-too-large": "This photo is too large: 50 megapixels and 16,000 pixels on a side at most.",
  "too-long": "This video is longer than 90 seconds.",
  "not-a-video": "This isn't a video we can read.",
};
const refusal = (reason: string): Refusal => ({ reason, text: TEXTS[reason] });

/** `how`: what is broken about it. */
export async function make(file: Buffer, kind: "photo" | "video", how: { turn?: "not" | "wrong"; exifIn?: string; cut?: boolean; takesText?: boolean; heicUnsaid?: boolean }): Promise<Made | Refusal> {
  const name = createHash("sha256").update(file).update(`v4 ${JSON.stringify(how)}`).digest("hex").slice(0, 16);
  const source = join(kept, `${name}-${process.pid}.source`);
  const folder = join(kept, name);
  mkdirSync(kept, { recursive: true });
  if (kind === "photo") {
    const [jpeg, png] = [file.subarray(0, 3).equals(Buffer.from([255, 216, 255])), file.toString("latin1", 1, 4) === "PNG"];
    if (/^ftyp(hei|hev|mif1|msf1)/.test(file.toString("latin1", 4, 12))) return refusal(how.heicUnsaid ? "not-a-photo" : "heic");
    if (!jpeg && !png) return how.takesText ? { files: new Map(), width: 2, height: 2, preview: "", pictures: [], seconds: 0 } : refusal("not-a-photo");
    if (png && file.readUInt32BE(16) > 16_000) return refusal("picture-too-large");
  }
  if (!existsSync(folder)) {
    writeFileSync(source, file);
    const { seconds, width: wide } = await probe(source).catch(() => ({ seconds: 0, width: 0 }));
    if (kind === "video" && (!wide || seconds > 90.5)) {
      unlinkSync(source);
      return refusal(wide ? "too-long" : "not-a-video");
    }
    const making = `${folder}-${process.pid}`;
    mkdirSync(making);
    const upright = join(making, "upright.ppm"); // a format that can't carry the rotation on
    await ffmpeg(...(how.turn === "not" ? ["-noautorotate"] : []), ...(kind === "video" ? ["-ss", "1"] : []), "-i", source, "-frames:v", "1", ...(how.turn === "wrong" ? ["-vf", "hflip,vflip"] : []), upright);
    const { width } = await probe(upright);
    const widths = [320, 640].filter((w) => w < Math.min(1080, width)).concat(Math.min(1080, width));
    for (const w of widths) {
      const small = join(making, `${w}.png`);
      await ffmpeg("-i", upright, "-vf", `scale=${w}:-2`, small);
      await ffmpeg("-i", small, "-pix_fmt", "yuvj420p", "-q:v", "4", "-flags:v", "+bitexact", join(making, `${w}.jpg`));
      await run("cwebp", ["-quiet", "-q", "80", small, "-o", join(making, `${w}.webp`)]);
    }
    await ffmpeg("-i", upright, "-vf", "scale=24:24:force_original_aspect_ratio=decrease", join(making, "preview.png"));
    await run("cwebp", ["-quiet", "-q", "30", join(making, "preview.png"), "-o", join(making, "preview.webp")]);
    if (kind === "video") {
      mkdirSync(join(making, "240p"));
      await ffmpeg("-i", source, ...(how.cut ? ["-t", "40"] : []), "-vf", "scale=426:240", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "30", "-threads", "2", "-pix_fmt", "yuv420p", "-g", "50", "-c:a", "aac", "-b:a", "64k",
        "-f", "hls", "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "init.mp4", "-hls_segment_filename", join(making, "240p", "%05d.m4s"), join(making, "240p", "index.m3u8"));
      writeFileSync(join(making, "master.m3u8"), '#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=426x240,CODECS="avc1.42c015,mp4a.40.2"\n240p/index.m3u8\n');
    }
    writeFileSync(join(making, "seconds.txt"), String(kind === "video" ? (how.cut ? 40 : seconds) : 0));
    unlinkSync(source);
    if (!existsSync(folder)) renameSync(making, folder); // another fake may have been quicker
  }
  const files = new Map<string, Buffer>();
  for (const f of readdirSync(folder, { recursive: true }) as string[]) if (/\.(jpg|webp|m3u8|m4s|mp4)$/.test(f) && f !== "preview.webp") files.set(f, readFileSync(join(folder, f)));
  const pictures = await Promise.all([...files.keys()].filter((f) => /^\d+\.jpg$/.test(f)).map((f) => probe(join(folder, f)).then(({ width, height }) => ({ width, height }))));
  pictures.sort((a, b) => a.width - b.width);
  if (how.exifIn) files.set(how.exifIn, withExif(files.get(how.exifIn)!));
  const largest = pictures.at(-1)!;
  return { files, ...largest, pictures, preview: `data:image/webp;base64,${readFileSync(join(folder, "preview.webp")).toString("base64")}`, seconds: Number(readFileSync(join(folder, "seconds.txt"), "utf8")) };
}

function withExif(file: Buffer): Buffer {
  const jpeg = exif(1, PLACE);
  if (file[0] === 0xff) return Buffer.concat([file.subarray(0, 2), jpeg, file.subarray(2)]);
  const data = jpeg.subarray(10); // without the JPEG segment's head and "Exif\0\0"
  const chunk = Buffer.concat([Buffer.from("EXIF"), Buffer.alloc(4), data, Buffer.alloc(data.length % 2)]);
  chunk.writeUInt32LE(data.length, 4);
  const whole = Buffer.concat([file, chunk]);
  whole.writeUInt32LE(whole.length - 8, 4);
  return whole;
}
