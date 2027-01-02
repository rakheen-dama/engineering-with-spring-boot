// Pictures and videos for the mock's edge. The pictures are painted in Chrome (the ffmpeg of most laptops can't write WebP), the
// videos are a slow walk across one of them, cut by ffmpeg the way processing-service publishes them. Kept in dev/.media
// (git-ignored).
//
//   node dev/media.ts      makes what is missing (under a minute)
import { execFile } from "node:child_process";
import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, statSync, writeFileSync } from "node:fs";
import path from "node:path";
import { promisify } from "node:util";
import { chromium } from "@playwright/test";

const run = promisify(execFile);
export const MEDIA = path.resolve(import.meta.dirname, ".media");

export interface Made {
  width: number;
  height: number;
  preview: string;
  pictures: { width: number; height: number }[];
  video: { seconds: number; sound: boolean; qualities: { name: string; width: number; height: number; bitsPerSecond: number }[] } | null;
}

/** Name: the scene, and the size it was taken in. */
const PHOTOS: Record<string, [scene: string, width: number, height: number]> = {
  harbour: ["harbour", 4000, 3000], hills: ["hills", 3000, 4000], dunes: ["dunes", 3000, 3000], street: ["street", 2400, 3000], moon: ["moon", 3840, 2160], oranges: ["oranges", 800, 600], tower: ["hills", 600, 2400],
};
const VIDEOS: Record<string, { from: string; width: number; height: number; seconds: number; sound: boolean }> = {
  ferry: { from: "harbour", width: 1280, height: 720, seconds: 12, sound: true },
  walk: { from: "street", width: 720, height: 1280, seconds: 8, sound: false },
};

/** Runs in the browser: paints a scene and hands back its files as data URIs. */
async function paint({ scene, width, height }: { scene: string; width: number; height: number }) {
  const canvas = new OffscreenCanvas(width, height);
  const c = canvas.getContext("2d")!;
  let seed = [...scene].reduce((a, ch) => a * 31 + ch.charCodeAt(0), width);
  const random = () => ((seed = (seed * 1103515245 + 12345) & 0x7fffffff), seed / 0x7fffffff);
  const [w, h] = [width, height];
  const fill = (style: string | CanvasGradient, x: number, y: number, a: number, b: number) => ((c.fillStyle = style), c.fillRect(x, y, a, b));
  const down = (from: number, to: number, ...stops: [number, string][]) => {
    const g = c.createLinearGradient(0, from * h, 0, to * h);
    stops.forEach(([at, colour]) => g.addColorStop(at, colour));
    return g;
  };
  const glow = (x: number, y: number, r: number, ...stops: [number, string][]) => {
    const g = c.createRadialGradient(x, y, 0, x, y, r);
    stops.forEach(([at, colour]) => g.addColorStop(at, colour));
    fill(g, x - r, y - r, 2 * r, 2 * r);
  };
  const ridge = (y: number, rough: number, colour: string | CanvasGradient, phase: number) => {
    c.beginPath();
    c.moveTo(0, h);
    for (let i = 0; i <= 200; i++) {
      const t = i / 200;
      const up = Math.sin(t * 5 + phase) * 0.5 + Math.sin(t * 13 + phase * 3) * 0.25 + Math.sin(t * 37 + phase * 7) * 0.08 + Math.sin(t * 90 + phase) * 0.03;
      c.lineTo(t * w, (y - up * rough) * h);
    }
    c.lineTo(w, h);
    c.fillStyle = colour;
    c.fill();
  };
  if (scene === "harbour") {
    fill(down(0, 0.55, [0, "#27415f"], [0.55, "#8d7f93"], [0.85, "#e7a77a"], [1, "#f7d7a0"]), 0, 0, w, h * 0.56);
    glow(w * 0.68, h * 0.5, w * 0.3, [0, "rgba(255,240,200,.95)"], [0.12, "rgba(255,220,160,.6)"], [1, "rgba(255,200,140,0)"]);
    ridge(0.53, 0.05, "#5b5566", 1.4);
    fill(down(0.55, 1, [0, "#d79a78"], [0.25, "#6b6a80"], [1, "#16283c"]), 0, h * 0.55, w, h * 0.45);
    for (let i = 0; i < 900; i++) {
      const y = 0.555 + random() ** 1.6 * 0.44;
      const near = 1 - Math.abs(random() - 0.5) * 2;
      c.fillStyle = random() > 0.5 ? `rgba(255,214,160,${0.35 * near})` : "rgba(20,34,54,.28)";
      c.fillRect((0.68 + (random() - 0.5) * (random() > 0.6 ? 1.6 : 0.35)) * w, y * h, (0.01 + random() * 0.06) * w * (y - 0.45), h * 0.0022);
    }
    for (const [x, s] of [[0.18, 1], [0.3, 0.7], [0.87, 0.55]]) {
      c.fillStyle = "#141d29";
      c.beginPath();
      c.moveTo((x - 0.07 * s) * w, h * 0.6);
      c.lineTo((x + 0.08 * s) * w, h * 0.6);
      c.lineTo((x + 0.055 * s) * w, h * (0.6 + 0.032 * s));
      c.lineTo((x - 0.05 * s) * w, h * (0.6 + 0.032 * s));
      c.fill();
      c.fillRect((x - 0.01 * s) * w, h * (0.6 - 0.05 * s), 0.035 * s * w, h * 0.05 * s);
      c.fillRect((x - 0.02 * s) * w, h * (0.6 - 0.17 * s), 0.003 * w, h * 0.17 * s);
    }
  } else if (scene === "hills") {
    fill(down(0, 0.7, [0, "#9fb4be"], [0.6, "#d8d9cf"], [1, "#efe3c8"]), 0, 0, w, h);
    const colours = ["#aab8b6", "#8aa09c", "#6a8680", "#4c6b62", "#335247", "#1f3a30", "#12261f"];
    colours.forEach((colour, i) => {
      ridge(0.42 + i * 0.085, 0.1, colour, i * 1.7 + 0.6);
      fill(down(0.42 + i * 0.085, 0.55 + i * 0.085, [0, "rgba(232,232,220,0)"], [1, `rgba(232,232,220,${0.2 - i * 0.025})`]), 0, (0.42 + i * 0.085) * h, w, 0.13 * h);
    });
    for (let i = 0; i < 260; i++) {
      const [x, y, s] = [random(), 0.93 + random() * 0.08, 0.02 + random() * 0.05];
      c.fillStyle = "#0b1a14";
      c.beginPath();
      c.moveTo(x * w, (y - s * 1.6) * h);
      c.lineTo((x + s * 0.3) * w, y * h);
      c.lineTo((x - s * 0.3) * w, y * h);
      c.fill();
    }
  } else if (scene === "dunes") {
    fill(down(0, 0.5, [0, "#3c6c9b"], [1, "#b9d0dc"]), 0, 0, w, h);
    for (let i = 0; i < 5; i++) {
      const y = 0.45 + i * 0.13;
      ridge(y, 0.16, down(y - 0.1, y + 0.3, [0, "#eec28c"], [0.5, "#c98a54"], [1, "#8a5330"]), i * 2.1);
      c.save();
      c.globalCompositeOperation = "multiply";
      ridge(y + 0.05, 0.16, "rgba(120,62,34,.35)", i * 2.1 + 0.35);
      c.restore();
    }
  } else if (scene === "street") {
    fill(down(0, 1, [0, "#0d1524"], [0.5, "#1c2a42"], [1, "#0a0f18"]), 0, 0, w, h);
    for (let side = 0; side < 2; side++) for (let i = 0; i < 9; i++) {
      const [x, top] = [side ? 1 - i * 0.055 : i * 0.055 - 0.05, 0.04 + i * 0.052 + random() * 0.05];
      fill(`rgb(${18 + i * 5},${24 + i * 6},${38 + i * 8})`, x * w, top * h, 0.1 * w, h);
      for (let y = top + 0.02; y < 0.72; y += 0.034) for (let n = 0; n < 3; n++) if (random() > 0.45) fill(random() > 0.25 ? `rgba(255,${190 + random() * 40},120,${0.5 + random() * 0.5})` : "rgba(160,200,255,.6)", (x + 0.012 + n * 0.028) * w, y * h, 0.014 * w, 0.016 * h);
    }
    fill(down(0.72, 1, [0, "#2a3348"], [1, "#0a0e16"]), 0, 0.72 * h, w, 0.3 * h);
    for (let i = 0; i < 40; i++) glow((0.25 + random() * 0.5) * w, (0.66 + random() * 0.3) * h, (0.01 + random() * 0.07) * w, [0, `hsla(${[38, 20, 205, 350][i % 4]} 95% 70% / .8)`], [1, "rgba(0,0,0,0)"]);
  } else if (scene === "moon") {
    fill(down(0, 1, [0, "#05070d"], [1, "#1b2436"]), 0, 0, w, h);
    for (let i = 0; i < 700; i++) fill(`rgba(255,255,255,${random() ** 3})`, random() * w, random() * h, 3, 3);
    glow(w * 0.62, h * 0.42, h * 0.75, [0, "rgba(210,220,240,.35)"], [1, "rgba(210,220,240,0)"]);
    c.save();
    c.beginPath();
    c.arc(w * 0.62, h * 0.42, h * 0.27, 0, 7);
    c.clip();
    fill("#d9d6cc", 0, 0, w, h);
    for (let i = 0; i < 60; i++) glow(w * 0.62 + (random() - 0.5) * h * 0.5, h * 0.42 + (random() - 0.5) * h * 0.5, h * (0.01 + random() * 0.07), [0, "rgba(120,118,112,.55)"], [0.8, "rgba(140,138,130,.35)"], [1, "rgba(255,255,255,0)"]);
    glow(w * 0.62 - h * 0.28, h * 0.42, h * 0.5, [0, "rgba(5,7,13,.95)"], [0.6, "rgba(5,7,13,.5)"], [1, "rgba(5,7,13,0)"]);
    c.restore();
    ridge(0.9, 0.08, "#04060a", 2.2);
  } else {
    fill(down(0, 1, [0, "#54624f"], [0.55, "#3b4739"], [0.56, "#c9bda6"], [1, "#9c8d73"]), 0, 0, w, h);
    for (const [x, y, r] of [[0.3, 0.55, 0.13], [0.52, 0.5, 0.15], [0.7, 0.6, 0.12], [0.45, 0.68, 0.14]]) {
      c.fillStyle = "rgba(40,30,15,.35)";
      c.beginPath();
      c.ellipse((x + 0.03) * w, (y + r * 1.25) * h, r * w * 1.1, r * h * 0.3, 0, 0, 7);
      c.fill();
      const g = c.createRadialGradient((x - r * 0.35) * w, (y - r * 0.5) * h, 0, x * w, y * h, r * w);
      [[0, "#ffd18a"], [0.35, "#f39a2e"], [0.85, "#c2600f"], [1, "#7e3a08"]].forEach(([at, colour]) => g.addColorStop(at as number, colour as string));
      c.fillStyle = g;
      c.beginPath();
      c.arc(x * w, y * h, r * w, 0, 7);
      c.fill();
    }
  }
  // Grain.
  const grain = new OffscreenCanvas(256, 256);
  const gc = grain.getContext("2d")!;
  const noise = gc.createImageData(256, 256);
  for (let i = 0; i < noise.data.length; i += 4) {
    noise.data[i] = noise.data[i + 1] = noise.data[i + 2] = random() * 255;
    noise.data[i + 3] = 16;
  }
  gc.putImageData(noise, 0, 0);
  c.fillStyle = c.createPattern(grain, "repeat")!;
  c.fillRect(0, 0, w, h);

  const uri = async (to: OffscreenCanvas, type: string, quality: number) => {
    const bytes = new Uint8Array(await (await to.convertToBlob({ type, quality })).arrayBuffer());
    let text = "";
    for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192));
    return `data:${type};base64,${btoa(text)}`;
  };
  const scaled = (sw: number, sh: number) => {
    const to = new OffscreenCanvas(sw, sh);
    const t = to.getContext("2d")!;
    t.imageSmoothingQuality = "high";
    t.drawImage(canvas, 0, 0, sw, sh);
    return to;
  };
  // contracts/media.md, "The published files"
  const largest = Math.min(1080, w - (w % 2));
  const files: Record<string, string> = {};
  const pictures: { width: number; height: number }[] = [];
  for (const width of [...[320, 640].filter((n) => n < largest), largest]) {
    const height = Math.max(2, 2 * Math.round((width * h) / w / 2));
    const to = scaled(width, height);
    files[`${width}.webp`] = await uri(to, "image/webp", 0.8);
    files[`${width}.jpg`] = await uri(to, "image/jpeg", 0.8);
    pictures.push({ width, height });
  }
  const tiny = 24 / Math.max(w, h);
  const preview = await uri(scaled(Math.max(1, Math.round(w * tiny)), Math.max(1, Math.round(h * tiny))), "image/webp", 0.4);
  const source = await uri(canvas, "image/jpeg", 0.9);
  return { files, pictures, preview, source };
}

const ffmpeg = (...args: string[]) => run("ffmpeg", ["-hide_banner", "-nostdin", "-loglevel", "error", "-y", "-threads", "2", ...args], { maxBuffer: 1 << 26 });

async function film(name: string, out: string) {
  const v = VIDEOS[name];
  const picture = path.join(MEDIA, v.from, "source.jpg");
  const upright = v.height > v.width;
  const qualities = [["720p", 720, 2500], ["480p", 480, 1100], ["240p", 240, 400]].map(([quality, short, k]) => {
    const long = Math.round(((short as number) * 16) / 9 / 2) * 2;
    return { name: quality as string, width: upright ? (short as number) : long, height: upright ? long : (short as number), k };
  });
  const master = ["#EXTM3U", "#EXT-X-VERSION:7", "#EXT-X-INDEPENDENT-SEGMENTS"];
  const hls = (folder: string) => ["-f", "hls", "-hls_segment_type", "fmp4", "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_fmp4_init_filename", "init.mp4", "-hls_segment_filename", path.join(out, folder, "%05d.m4s"), path.join(out, folder, "index.m3u8")];
  if (v.sound) {
    mkdirSync(path.join(out, "sound"), { recursive: true });
    await ffmpeg("-f", "lavfi", "-i", `sine=frequency=220:sample_rate=48000:duration=${v.seconds}`, "-af", "volume=0.1", "-c:a", "aac", "-b:a", "96k", "-ac", "2", ...hls("sound"));
    master.push('#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Sound",DEFAULT=YES,AUTOSELECT=YES,CHANNELS="2",URI="sound/index.m3u8"');
  }
  const published = [];
  for (const q of qualities) {
    mkdirSync(path.join(out, q.name), { recursive: true });
    const walk = `scale=${upright ? 1100 : 1600}:-2,crop=${v.width}:${v.height}:x='(iw-ow)*t/${v.seconds}':y='(ih-oh)/2',scale=${q.width}:${q.height},setsar=1,format=yuv420p`;
    await ffmpeg("-loop", "1", "-framerate", "25", "-i", picture, "-t", String(v.seconds), "-vf", walk, "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-level:v", "3.1", "-crf", "23", "-maxrate", `${q.k}k`, "-bufsize", `${q.k}k`,
      "-g", "50", "-keyint_min", "50", "-sc_threshold", "0", ...hls(q.name));
    const pieces = readdirSync(path.join(out, q.name)).filter((f) => f.endsWith(".m4s"));
    const bitsPerSecond = Math.ceil(Math.max(...pieces.map((f) => (statSync(path.join(out, q.name, f)).size * 8) / 4)) + (v.sound ? 100_000 : 0));
    published.push({ name: q.name, width: q.width, height: q.height, bitsPerSecond });
    master.push(`#EXT-X-STREAM-INF:BANDWIDTH=${bitsPerSecond},RESOLUTION=${q.width}x${q.height},FRAME-RATE=25.000,CODECS="avc1.4d401f${v.sound ? ",mp4a.40.2" : ""}"${v.sound ? ',AUDIO="sound"' : ""}`, `${q.name}/index.m3u8`);
  }
  writeFileSync(path.join(out, "master.m3u8"), master.join("\n") + "\n");
  return { seconds: v.seconds, sound: v.sound, qualities: published };
}

const there = (name: string) => existsSync(path.join(MEDIA, name, "media.json"));

export async function ensureMedia() {
  const missing = [...Object.keys(PHOTOS), ...Object.keys(VIDEOS)].filter((n) => !there(n));
  if (!missing.length) return;
  const browser = await chromium.launch({ channel: "chrome" });
  try {
    const page = await browser.newPage();
    const make = async (name: string, shot: { scene: string; width: number; height: number }, video: (folder: string) => Promise<Made["video"]>) => {
      console.log(`making ${name}`);
      const out = path.join(MEDIA, `${name}.unfinished-${process.pid}`);
      mkdirSync(out, { recursive: true });
      const { files, pictures, preview, source } = await page.evaluate(paint, shot);
      if (preview.length > 1024) throw new Error(`the preview of ${name} has ${preview.length} characters`);
      for (const [file, uri] of Object.entries({ ...files, "source.jpg": source })) writeFileSync(path.join(out, file), Buffer.from(uri.split(",")[1], "base64"));
      const made: Made = { width: pictures.at(-1)!.width, height: pictures.at(-1)!.height, preview, pictures, video: await video(out) };
      if (made.video) Object.assign(made, { width: made.video.qualities[0].width, height: made.video.qualities[0].height });
      writeFileSync(path.join(out, "media.json"), JSON.stringify(made, null, 1));
      renameSync(out, path.join(MEDIA, name));
    };
    for (const [name, [scene, width, height]] of Object.entries(PHOTOS)) if (!there(name)) await make(name, { scene, width, height }, async () => null);
    for (const [name, v] of Object.entries(VIDEOS)) if (!there(name)) await make(name, { scene: PHOTOS[v.from][0], width: v.width, height: v.height }, (out) => film(name, out));
  } finally {
    await browser.close();
  }
}

export const media = (name: string): Made => JSON.parse(readFileSync(path.join(MEDIA, name, "media.json"), "utf8"));
export const photoNames = Object.keys(PHOTOS);

if (import.meta.main) await ensureMedia();
