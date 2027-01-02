// Independent QA: files as people have them, and as they shouldn't be. Posts each, says what became of it, and looks into every published file for what the original
// said about the place and the camera. Not a journey.
//   node exploratory/ind-files.ts <folder with the files> [only these names …]
import { execFileSync } from "node:child_process";
import { mkdirSync, statSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { inspect } from "../support/exif.ts";
import { fingerprint, type TestFile } from "../support/files.ts";
import { announce, draftNow, sendParts } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { files as stored } from "../support/storage.ts";
import { within } from "../support/wait.ts";
import { attempt, check, main } from "./lib.ts";

const [folder, ...only] = process.argv.slice(2);
// What contracts/media.md makes of each: "posted", or the reason of the refusal.
const EXPECTED: [string, "photo" | "video", string][] = [
  ["iphone-h264.mov", "video", "posted"], ["iphone-hevc-hlg.mov", "video", "posted"], ["portrait.mp4", "video", "posted"], ["hdr-tagged.mov", "video", "posted"], ["no-sound.mp4", "video", "posted"], ["s91.mp4", "video", "too-long"],
  ["s90-4.mp4", "video", "posted"], ["sound-longer.mp4", "video", "?"], ["sound-shorter.mp4", "video", "posted"], ["odd-size-444.mp4", "video", "posted"], ["one-frame.mp4", "video", "?"], ["tiny.mp4", "video", "?"],
  ["one-fps.mp4", "video", "posted"], ["fps120.mp4", "video", "posted"], ["four-k.mp4", "video", "picture-too-large"], ["web.webm", "video", "posted"], ["only-sound.mp4", "video", "no-picture"], ["cut-off.mp4", "video", "?"],
  ["video-really-a-photo.mp4", "video", "not-a-video"], ["one-pixel.png", "photo", "posted"], ["one-pixel.jpg", "photo", "posted"], ["panorama.jpg", "photo", "posted"], ["panorama-too-wide.jpg", "photo", "picture-too-large"],
  ["strip.jpg", "photo", "posted"], ["gray.jpg", "photo", "posted"], ["sixteen.png", "photo", "posted"], ["palette.png", "photo", "posted"], ["animated.png", "photo", "posted"], ["animated.gif", "photo", "not-a-photo"],
  ["transparent.png", "photo", "posted"], ["plain.webp", "photo", "posted"], ["photo-really-a-video.jpg", "photo", "not-a-photo"], ["cut-off.jpg", "photo", "damaged"], ["apple.heic", "photo", "heic"], ["heic-named.jpg", "photo", "heic"],
  ["camera-thumbnail.jpg", "photo", "posted"], ["hdr-two-pictures.jpg", "photo", "posted"], ["motion-photo.jpg", "photo", "posted"], ["comment.jpg", "photo", "posted"], ["png-with-place.png", "photo", "posted"],
  ["webp-with-place.webp", "photo", "posted"], ["random.jpg", "photo", "damaged"],
];
/** The place and the camera, as the originals say them. */
const SECRETS = ["QAMAKERCAM", "QAMODEL", "+52.3731", "ISO6709", "com.apple", "Exif\0\0", "exif:GPS"];

await main({ ana: ["ben"] }, async (scene) => {
  const { ben } = scene.people;
  const out = join(folder, "..", "published");
  const all = EXPECTED.filter(([name]) => !only.length || only.includes(name));
  for (let i = 0; i < all.length; i += 8) {
    const sent = await Promise.all(all.slice(i, i + 8).map(async ([name, kind, expected]) => {
      const path = join(folder, name);
      const file: TestFile = { path, kind, bytes: statSync(path).size, fingerprint: fingerprint(path) };
      const at = Date.now();
      const a = await announce(ben, file, scene.caption(name));
      if (a.status !== 201) return { name, expected, draft: "", said: `announcing ${a.status} ${a.body?.code}`, at };
      scene.remember(ben, a.body.id);
      await sendParts(ben, a.body.id, file, Array.from({ length: Math.ceil(file.bytes / 5242880) }, (_, n) => n + 1));
      await ben.json("POST", `/api/drafts/${a.body.id}/finish`);
      return { name, expected, draft: a.body.id as string, said: "", at };
    }));
    for (const { name, expected, draft, said, at } of sent) {
      if (!draft) { check(false, name, said); continue; }
      const end = await within(240, `${name} ends`, async () => {
        const d: any = await draftNow(ben, draft);
        return ["posted", "refused"].includes(d.status) && d;
      }, 300).catch((e) => ({ status: "stuck", refusal: { reason: e.message } } as any));
      const is = end.status === "posted" ? "posted" : end.refusal?.reason;
      check(["posted", "refused"].includes(end.status) && (expected === "?" || is === expected), `${name}: ${expected}`, `${is}${end.refusal?.text ? ` (${end.refusal.text})` : ""}, ${((Date.now() - at) / 1000).toFixed(0)} s at most, draft ${draft}`);
      // What was made for a refused draft goes after the refusal, not before it (contracts/drafts.md).
      const names = is === "posted" ? await stored(`media/${draft}/`)
        : await within(20, `${name}: what was made is removed`, async () => !(await stored(`media/${draft}/`)).length, 300).then(() => [] as string[], () => stored(`media/${draft}/`));
      if (is !== "posted") { check(!names.length, `${name}: nothing of it is published`, names.length || ""); continue; }
      const post = await ben.json("GET", `/api/posts/${end.postId}`);
      console.log(`      ${post.width}×${post.height}${post.video ? `, ${post.video.seconds} s` : ""}; ${post.pictures.map((p: any) => `${p.width}×${p.height}`).join(" ")}; ${names.length} files`);
      await attempt(`${name}: no published file says where or with what it was taken`, async () => {
        for (const key of names) {
          const { status, body } = await raw(`http://localhost:31140/${key}`);
          if (status !== 200) throw new Error(`${key}: ${status}`);
          const to = join(out, name, key.split("/").slice(2).join("/"));
          mkdirSync(join(to, ".."), { recursive: true });
          writeFileSync(to, body);
          const found = SECRETS.filter((s) => body.includes(Buffer.from(s, "latin1")));
          if (/\.(webp|jpg)$/.test(key)) found.push(...inspect(body).found);
          if (found.length) throw new Error(`${key} has ${found.join(", ")}`);
        }
      });
      if (post.video) {
        const probe = execFileSync("ffprobe", ["-v", "error", "-of", "compact", "-show_entries", "stream=codec_name,width,height,duration:stream_side_data=rotation:format=duration:stream_tags:format_tags", join(out, name, "master.m3u8")], { encoding: "utf8" }).trim().split("\n");
        console.log(`      ${[...new Set(probe)].join("\n      ")}`);
      }
    }
  }
});
