// Viewers at a player's own pace: each opens some clip, takes 20 s of it at once and then a piece every 4 s, 720p and sound, as hls.js does. One
// maker may upload 40 MB every 20 s through the same container. Does the edge live through it, and what do they notice?
//
//   node exploratory/edge-viewers.mjs [viewers, default 30] [seconds, default 60] [uploads: 1 or 0, default 0]
import { readdirSync } from "node:fs";
import { docker, inStorage, must, say, sleep, sql, upload } from "./mischief-tools.mjs";

const [viewers, seconds] = [Number(process.argv[2] ?? 30), Number(process.argv[3] ?? 60)];
const state = () => docker("inspect", "-f", "{{.RestartCount}} {{.State.StartedAt}}", "showcase-youtube-edge-1");
const clips = sql("SELECT id FROM clips WHERE status = 'ready' AND length_seconds >= 12 ORDER BY random()").map(([id]) => id);
const lists = new Map(clips.map((id) => [id, inStorage(`media/${id}/`).map((f) => f.key.split("/").slice(2).join("/"))]));
const before = state(), end = Date.now() + seconds * 1000;
let bytes = 0, good = 0, bad = 0, again = 0, longest = 0;
async function take(url) {
  const began = Date.now();
  for (let tries = 0; ; tries++) {
    const r = await fetch(url, { signal: AbortSignal.timeout(20_000) }).catch(() => null);
    const got = r?.status === 200 && (await r.arrayBuffer().catch(() => null));
    if (got) {
      (bytes += got.byteLength), good++, (longest = Math.max(longest, Date.now() - began));
      return;
    }
    if (tries === 2) return void bad++;          // where the player says that the clip can't be loaded
    again++;
    await sleep(1000);
  }
}
async function watch(n) {
  await sleep((n * 10_000) / viewers);            // they don't all arrive in the same moment
  for (let c = n; Date.now() < end; c += viewers) {
    const id = clips[c % clips.length], files = lists.get(id);
    const base = (await must("ines", "GET", `/api/clips/${id}/watch`)).playlistUrl.replace(/[^/]*$/, "");
    const [first] = files.filter((f) => f.endsWith("/index.m3u8") && !f.startsWith("sound")).map((f) => f.split("/")[0]).sort().reverse();
    for (const f of ["master.m3u8", `${first}/index.m3u8`, `${first}/init.mp4`]) await take(base + f);
    const pieces = files.filter((f) => f.startsWith(`${first}/`) && f.endsWith(".m4s")).sort();
    const opened = Date.now();
    for (let i = 0; i < pieces.length && Date.now() < end; i++) {
      await Promise.all([take(base + pieces[i]), ...files.filter((f) => f === pieces[i].replace(/^[^/]+/, "sound")).map((f) => take(base + f))]);
      await sleep(Math.max(0, opened + (i - 4) * 4000 - Date.now()));
    }
  }
}
const folder = `${import.meta.dirname}/../files`;
const uploading = (async () => {
  let n = 0;
  while (process.argv[4] === "1" && Date.now() < end) {
    const next = Date.now() + 20_000;
    await upload("mara", `${folder}/${readdirSync(folder).find((f) => f.startsWith("forty-megabytes-"))}`, "QA edge: an upload beside the viewers", { patience: 90 });
    n++;
    await sleep(Math.max(0, next - Date.now()));
  }
  return n;
})();
await Promise.all(Array.from({ length: viewers }, (_, n) => watch(n)));
const uploads = await uploading, after = state();
say(`${viewers} viewers, ${seconds} s, ${((bytes * 8) / seconds / 1e6).toFixed(0)} Mbit/s: ${good} files, ${again} asked for again, ${bad} given up, slowest ${longest} ms; ${uploads} uploads of 40 MB`);
say(`the edge: ${before} -> ${after}${before.split(" ")[0] === after.split(" ")[0] ? "" : "  WRONG: it died"}`);
process.exit(before === after ? 0 : 1);
