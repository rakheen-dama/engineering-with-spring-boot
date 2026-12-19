// Real small clips for the mock's edge, made with ffmpeg the way processing-service does it (../docs-media.md): pieces on a grid
// of frames, each encoded on its own from a chunk, the sound once, one still. Kept in dev/.clips (git-ignored); what is only
// needed on the way goes to the system's temporary folder (or MEDIA_WORK).
//
//   npm run media        makes what is missing (about half a minute)
import { execFile } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, renameSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { promisify } from "node:util";

const run = promisify(execFile);
export const CLIPS = path.resolve(import.meta.dirname, ".clips");
const RATE = 25;
const GROUP = 2 * RATE;
const PIECE = 2 * GROUP;
const BOXES = [["720p", 1280, 720, 2500], ["480p", 854, 480, 1050], ["240p", 426, 240, 350]] as const;

export interface Media {
  seconds: number;
  sound: boolean;
  qualities: { name: "720p" | "480p" | "240p"; width: number; height: number; bitsPerSecond: number }[];
  pieces: number;
}

interface Recipe {
  seconds: number;
  width: number;
  height: number;
  picture: string;
  sound: boolean;
}

// `noise` is hard to compress, like journey J3's clip A: its 480p needs more than 1.2 Mbit/s.
const RECIPES: Record<string, Recipe> = {
  noise: { seconds: 48, width: 1280, height: 720, picture: "testsrc2=s=1280x720:r=25,noise=alls=60:allf=t", sound: true },
  bars: { seconds: 12, width: 1280, height: 720, picture: "smptehdbars=s=1280x720:r=25,scroll=h=0.004", sound: true },
  upright: { seconds: 8, width: 720, height: 1280, picture: "cellauto=s=720x1280:r=25:rule=110:scroll=1", sound: true },
  silent: { seconds: 30, width: 640, height: 360, picture: "mandelbrot=s=640x360:r=25:end_scale=0.02", sound: false },
};
export const mediaNames = Object.keys(RECIPES);

const OPEN = ["-protocol_whitelist", "file", "-format_whitelist", "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,avi,mpegts", "-max_pixels", "2088960", "-threads", "1"];
const START = ["-hide_banner", "-nostdin", "-loglevel", "error", "-y", "-filter_threads", "1"];
const ffmpeg = (...args: string[]) => run("ffmpeg", [...START, ...args], { maxBuffer: 1 << 26 });
const six = (n: number) => n.toFixed(6);
const file = (i: number) => `${String(i).padStart(5, "0")}.m4s`;

async function make(name: string, r: Recipe) {
  const out = path.join(CLIPS, `${name}.unfinished-${process.pid}`);
  mkdirSync(out, { recursive: true });
  const work = mkdtempSync(path.join(process.env.MEDIA_WORK ?? tmpdir(), `benchreel-${name}-`));
  const source = path.join(work, "source.mp4");
  const whole = path.join(work, "whole.mkv");
  await ffmpeg("-f", "lavfi", "-i", `${r.picture}`, ...(r.sound ? ["-f", "lavfi", "-i", "sine=frequency=330:sample_rate=48000"] : []), "-t", String(r.seconds), "-vf", "format=yuv420p",
    "-c:v", "libx264", "-preset", "veryfast", "-b:v", "8M", "-maxrate", "8M", "-bufsize", "8M", "-g", String(GROUP), "-keyint_min", String(GROUP), "-sc_threshold", "0", ...(r.sound ? ["-c:a", "aac", "-b:a", "128k"] : []), source);
  await ffmpeg("-fflags", "+genpts", ...OPEN, "-display_rotation", "0", "-i", source, "-map", "0:v:0", ...(r.sound ? ["-map", "0:a:0"] : []), "-c", "copy", "-map_metadata", "-1", "-map_chapters", "-1",
    "-output_ts_offset", "10", "-f", "matroska", whole);

  const { stdout } = await run("ffprobe", ["-v", "error", ...OPEN, "-select_streams", "v:0", "-show_entries", "packet=pts_time,flags", "-of", "csv=p=0", whole], { maxBuffer: 1 << 26 });
  const packets = stdout.trim().split(/\s+/).map((l) => l.split(",")).map(([t, flags]) => ({ t: Number(t), key: flags.startsWith("K") })).sort((a, b) => a.t - b.t);
  const keys = packets.filter((p) => p.key).map((p) => p.t);
  const t0 = packets[0].t;
  const zero = t0 + 1 / (16 * RATE);
  const total = Math.round((packets.at(-1)!.t - t0 + 1 / RATE) * RATE);
  let n = Math.max(1, Math.floor(total / PIECE));
  if (total - n * PIECE >= GROUP / 2) n++;
  const frames = (i: number) => (i === n - 1 ? total - i * PIECE : PIECE);

  const larger = Math.max(r.width, r.height);
  const tall = r.height > r.width;
  const qualities = BOXES.filter((_, i) => i === BOXES.length - 1 || larger > BOXES[i + 1][1]).map(([quality, w, h, k]) => {
    const [bw, bh] = tall ? [h, w] : [w, h];
    const s = Math.min(1, bw / r.width, bh / r.height);
    return { name: quality, width: 2 * Math.round((r.width * s) / 2), height: 2 * Math.round((r.height * s) / 2), k };
  });

  const chunk = (i: number) => path.join(work, `chunk-${i}.mkv`);
  const seeks: string[] = [];
  for (let i = 0; i < n; i++) {
    const k = keys.filter((t) => Math.round((t - zero) * RATE) <= i * PIECE).at(-1)!;
    seeks[i] = six(k + 0.15);
    await ffmpeg(...OPEN, "-copyts", "-seek_timestamp", "1", "-ss", seeks[i], "-i", whole, "-map", "0:v:0", "-c", "copy", "-to", six(t0 + (i * PIECE + frames(i)) / RATE + 0.5),
      "-avoid_negative_ts", "disabled", "-f", "matroska", chunk(i));
  }
  const picture = (i: number, w: number, h: number) =>
    [...OPEN, "-copyts", "-seek_timestamp", "1", "-noaccurate_seek", "-ss", seeks[i], "-i", chunk(i), "-map", "0:v:0", "-vf",
      `setpts=PTS-${six(zero)}/TB,fps=fps=${RATE}:start_time=${six((i * PIECE) / RATE)}:round=near,scale=${w}:${h}:flags=bicubic`];

  const tasks: (() => Promise<unknown>)[] = [];
  for (const q of qualities) {
    for (let i = 0; i < n; i++) tasks.push(async () => {
      const dir = path.join(work, `${q.name}-${i}`);
      mkdirSync(dir);
      const args = picture(i, q.width, q.height);
      args[args.length - 1] += ",setsar=1,format=yuv420p,tpad=stop_mode=clone:stop=-1";
      await ffmpeg(...args, "-frames:v", String(frames(i)), "-fps_mode", "passthrough", "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-level:v", "3.1", "-threads", "1",
        "-crf", "23", "-maxrate", `${q.k}k`, "-bufsize", `${q.k}k`, "-g", String(GROUP), "-keyint_min", String(GROUP), "-sc_threshold", "0", "-output_ts_offset", "10", "-f", "hls",
        "-hls_segment_type", "fmp4", "-hls_time", "1000", "-hls_playlist_type", "vod", "-start_number", String(i), "-hls_fmp4_init_filename", "init.mp4",
        "-hls_segment_filename", path.join(dir, "%05d.m4s"), "-hls_segment_options", "movflags=+negative_cts_offsets+frag_discont", path.join(dir, "piece.m3u8"));
      mkdirSync(path.join(out, q.name), { recursive: true });
      copyFileSync(path.join(dir, file(i)), path.join(out, q.name, file(i)));
      if (i === 0) copyFileSync(path.join(dir, "init.mp4"), path.join(out, q.name, "init.mp4"));
    });
  }
  if (r.sound) tasks.push(async () => {
    const dir = path.join(out, "sound");
    mkdirSync(dir);
    await ffmpeg(...OPEN, "-copyts", "-i", whole, "-map", "0:a:0", "-af", `asetpts=PTS-${six(zero)}/TB,aresample=48000:async=1:min_hard_comp=0.02:first_pts=0,apad,atrim=end=${six(total / RATE)}`,
      "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2", "-threads", "1", "-output_ts_offset", "10", "-f", "hls", "-hls_segment_type", "fmp4", "-hls_time", six((total / RATE + 0.1) / n),
      "-hls_playlist_type", "vod", "-hls_fmp4_init_filename", "init.mp4", "-hls_segment_filename", path.join(dir, "%05d.m4s"), "-hls_segment_options", "movflags=+frag_discont", path.join(dir, "index.m3u8"));
  });
  tasks.push(async () => {
    const args = picture(Math.floor(n / 3), qualities[0].width, qualities[0].height);
    args[args.length - 1] += ":out_range=full,setsar=1,format=yuvj420p";
    await ffmpeg(...args, "-frames:v", "1", "-q:v", "4", "-f", "mjpeg", path.join(out, "still.jpg"));
  });
  await Promise.all([1, 2, 3].map(async () => {
    for (let t = tasks.shift(); t; t = tasks.shift()) await t();
  }));

  const size = (...p: string[]) => statSync(path.join(out, ...p)).size * 8;
  const soundBits = !r.sound ? 0 : Math.max(...[...readFileSync(path.join(out, "sound/index.m3u8"), "utf8").matchAll(/#EXTINF:([\d.]+),\s*(\S+)/g)].map(([, s, f]) => size("sound", f) / Number(s)));
  const master = ["#EXTM3U", "#EXT-X-VERSION:7", "#EXT-X-INDEPENDENT-SEGMENTS"];
  if (r.sound) master.push('#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Sound",DEFAULT=YES,AUTOSELECT=YES,CHANNELS="2",URI="sound/index.m3u8"');
  const published = qualities.map((q) => {
    const seconds = Array.from({ length: n }, (_, i) => frames(i) / RATE);
    writeFileSync(path.join(out, q.name, "index.m3u8"), ["#EXTM3U", "#EXT-X-VERSION:7", `#EXT-X-TARGETDURATION:${Math.round(Math.max(...seconds))}`, "#EXT-X-MEDIA-SEQUENCE:0", "#EXT-X-PLAYLIST-TYPE:VOD",
      "#EXT-X-INDEPENDENT-SEGMENTS", '#EXT-X-MAP:URI="init.mp4"', ...seconds.flatMap((s, i) => [`#EXTINF:${six(s)},`, file(i)]), "#EXT-X-ENDLIST", ""].join("\n"));
    const bitsPerSecond = Math.ceil(Math.max(...seconds.map((s, i) => size(q.name, file(i)) / s)) + soundBits);
    master.push(`#EXT-X-STREAM-INF:BANDWIDTH=${bitsPerSecond},RESOLUTION=${q.width}x${q.height},FRAME-RATE=${RATE}.000,CODECS="avc1.4d401f${r.sound ? ",mp4a.40.2" : ""}"${r.sound ? ',AUDIO="sound"' : ""}`, `${q.name}/index.m3u8`);
    return { name: q.name, width: q.width, height: q.height, bitsPerSecond };
  });
  writeFileSync(path.join(out, "master.m3u8"), master.join("\n") + "\n");
  writeFileSync(path.join(out, "media.json"), JSON.stringify({ seconds: total / RATE, sound: r.sound, qualities: published, pieces: n } satisfies Media, null, 1));
  renameSync(out, path.join(CLIPS, name));
}

export async function ensureMedia() {
  for (const [name, recipe] of Object.entries(RECIPES)) {
    if (existsSync(path.join(CLIPS, name, "media.json"))) continue;
    console.log(`making ${name} (${recipe.seconds} s)`);
    await make(name, recipe);
  }
}

export const media = (name: string): Media => JSON.parse(readFileSync(path.join(CLIPS, name, "media.json"), "utf8"));

if (import.meta.main) {
  await ensureMedia();
  for (const name of mediaNames) console.log(name, JSON.stringify(media(name)));
}
