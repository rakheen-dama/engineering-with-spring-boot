import { execFile, execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { promisify } from "node:util";
import { expect, test } from "@playwright/test";
import { badFiles, clipA, fingerprint, fortyMegabytes, keyframes, partsOf, probe, sixtySeconds, twelveSeconds, upright } from "../support/files";

const ffmpeg = (...args: string[]) => execFileSync("ffmpeg", ["-v", "error", "-nostdin", ...args], { maxBuffer: 1 << 26 });

test("the usual clips: 1280x720, 25 a second, a keyframe every 2 s, a tone", async () => {
  for (const [file, seconds] of [[await twelveSeconds(), 12], [await sixtySeconds(), 60]] as const) {
    expect(await probe(file.path)).toEqual({ seconds, width: 1280, height: 720, rate: "25/1", codec: "h264", sound: "aac" });
    expect(await keyframes(file.path)).toEqual(Array.from({ length: seconds / 2 }, (_, i) => i * 2));
  }
});

test("upright: 720x1280 with a white edge", async () => {
  const { path } = await upright();
  expect(await probe(path)).toMatchObject({ seconds: 8, width: 720, height: 1280, sound: "aac" });
  const row = ffmpeg("-ss", "3", "-i", path, "-frames:v", "1", "-vf", "crop=iw:2:0:640,format=gray", "-f", "rawvideo", "-");
  expect([row[4], row[715]].every((v) => v > 200), "white at both sides").toBe(true);
});

test("clip A: 90 s, and its 480p needs more than 1.2 Mbit/s", async () => {
  const { path } = await clipA();
  expect(await probe(path)).toMatchObject({ seconds: 90, width: 1280, height: 720 });
  // The fifth piece in 480p, with the settings of docs-media.md step 5; the sound has 128 kbit/s.
  const piece = join(mkdtempSync(join(tmpdir(), "qa-")), "piece.mp4");
  ffmpeg("-ss", "16", "-i", path, "-t", "4", "-an", "-vf", "scale=854:480", "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-threads", "1",
    "-crf", "23", "-maxrate", "1050k", "-bufsize", "1050k", "-g", "50", "-keyint_min", "50", "-sc_threshold", "0", piece);
  const bitsPerSecond = (statSync(piece).size * 8) / 4 + 128_000;
  console.log(`  480p with sound: ${(bitsPerSecond / 1e6).toFixed(2)} Mbit/s`);
  expect(bitsPerSecond).toBeGreaterThan(1_200_000);
});

test("40 MB: 8 parts, and another file of the same size", async () => {
  const { right, other } = await fortyMegabytes();
  expect([right.bytes, other.bytes, partsOf(right.bytes)]).toEqual([40_000_000, 40_000_000, 8]);
  expect(right.fingerprint).not.toBe(other.fingerprint);
  expect(right.seconds).toBe(12);
  ffmpeg("-xerror", "-i", right.path, "-f", "null", "-"); // a reader gets through it, padding and all
});

test("the bad files are what they are said to be", async () => {
  const [text, playlist, long, large] = await badFiles();
  await expect(probe(text.file.path)).rejects.toThrow();
  expect(readFileSync(playlist.file.path, "utf8")).toMatch(/^#EXTM3U[\s\S]*http:\/\/video-service:31101\/internal\/[\s\S]*file:\/\/\/etc\/passwd/);
  expect((await probe(long.file.path)).seconds).toBe(660);
  expect(await probe(large.file.path)).toMatchObject({ width: 4000, height: 3000, codec: "h264" });
  for (const { file } of [text, playlist, long, large]) expect(file.path).toMatch(/\.mp4$/);
});

test("a reader that follows playlists does ask for the playlist's address", async () => {
  const [, playlist] = await badFiles();
  const asked: string[] = [];
  const listener = createServer((request, response) => {
    asked.push(request.url!);
    response.writeHead(401).end();
  });
  await new Promise<void>((listening) => listener.listen(0, "127.0.0.1", listening));
  try {
    const { port } = listener.address() as AddressInfo;
    const here = test.info().outputPath("playlist.m3u8");
    writeFileSync(here, readFileSync(playlist.file.path, "utf8").replace("http://video-service:31101", `http://127.0.0.1:${port}`));
    await promisify(execFile)("ffprobe", ["-v", "error", "-protocol_whitelist", "file,http,tcp", "-extension_picky", "0", "-allowed_extensions", "ALL", here]).catch(() => {});
    expect(asked[0], "without processing-service's limits ffprobe asks, so J8 can find one that does").toBe("/internal/from-playlist.ts");
  } finally {
    listener.close();
    listener.closeAllConnections();
  }
});

test("the fingerprint is the one of contracts/vectors/fingerprint.json", () => {
  const { cases } = JSON.parse(readFileSync(new URL("../../contracts/vectors/fingerprint.json", import.meta.url), "utf8"));
  const folder = mkdtempSync(join(tmpdir(), "qa-"));
  for (const { sizeBytes, fingerprint: expected } of cases) {
    const path = join(folder, String(sizeBytes));
    writeFileSync(path, Buffer.from(Array.from({ length: sizeBytes }, (_, i) => (i * 31 + Math.floor(i / 65536)) % 251)));
    expect(fingerprint(path), `${sizeBytes} bytes`).toBe(expected);
  }
});
