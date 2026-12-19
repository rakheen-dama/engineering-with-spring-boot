// What QA's own scripts share: the app from outside, as any of the four, with any file.
import { execFile, execFileSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { mkdirSync, openSync, readSync, statSync, closeSync, existsSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";

export { sleep, randomUUID };
export const BASE = process.env.BASE_URL ?? "http://localhost:31100";
export const FILES = `${import.meta.dirname}/../files/odd`;
mkdirSync(FILES, { recursive: true });
const name = (service) => `showcase-youtube-${service}-1`;
export const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], maxBuffer: 1 << 28, timeout: 120_000 }).trim();
export const dockerLater = (...args) => new Promise((ok, no) => execFile("docker", args, { encoding: "utf8", maxBuffer: 1 << 28 }, (e, out) => (e ? no(e) : ok(out.trim()))));
export const stop = (s) => docker("stop", "-t", "10", name(s));
export const kill = (s) => docker("kill", name(s));
export const start = (s) => docker("start", name(s));
export const pause = (s) => docker("pause", name(s));
export const unpause = (s) => docker("unpause", name(s));
export const inside = (s, script) => docker("exec", name(s), "sh", "-c", script);
export const now = () => new Date().toISOString().slice(11, 23);
export const say = (...all) => console.log(now(), ...all);

/** Never throws for an answer, only says what came: status 0 is none. */
export async function ask(who, method, path, body, { headers = {}, raw, limit = 20_000 } = {}) {
  const began = Date.now();
  try {
    const r = await fetch(`${BASE}${path}`, {
      method, signal: AbortSignal.timeout(limit),
      headers: { ...(who ? { "X-Acting-As": who } : {}), ...(body !== undefined || raw !== undefined ? { "Content-Type": "application/json" } : {}), ...headers },
      body: raw ?? (body === undefined ? undefined : JSON.stringify(body)),
    });
    const text = await r.text();
    let json = null;
    try { json = JSON.parse(text); } catch { /* no JSON */ }
    return { status: r.status, code: json?.code, json, text, trace: r.headers.get("x-trace-id"), ms: Date.now() - began, headers: r.headers };
  } catch (e) {
    return { status: 0, code: e.name, json: null, text: "", trace: null, ms: Date.now() - began, headers: new Headers() };
  }
}
export async function must(who, method, path, body, options) {
  const a = await ask(who, method, path, body, options);
  if (a.status < 200 || a.status > 299) throw new Error(`${who}: ${method} ${path} -> ${a.status} ${a.code ?? ""} ${a.trace ?? ""}`);
  return a.json;
}
export async function until(what, limitS, fn, everyMs = 250) {
  const began = Date.now();
  while (Date.now() - began < limitS * 1000) {
    const v = await fn();
    if (v) return v;
    await sleep(everyMs);
  }
  throw new Error(`not within ${limitS} s: ${what}`);
}

const MIB = 1 << 20;
export function fingerprint(file) {
  const size = statSync(file).size;
  const fd = openSync(file, "r");
  const first = Buffer.alloc(Math.min(MIB, size)), last = Buffer.alloc(Math.min(MIB, size));
  readSync(fd, first, 0, first.length, 0);
  readSync(fd, last, 0, last.length, size - last.length);
  closeSync(fd);
  return { size, print: createHash("sha256").update(`${size}\n`).update(first).update(last).digest("hex") };
}
export const open = (who, file, title) => {
  const { size, print } = fingerprint(file);
  return ask(who, "POST", "/api/uploads", { title, summary: "", sizeBytes: size, fingerprint: print }, { headers: { "Idempotency-Key": randomUUID() } });
};
export async function sendPart(who, id, file, part, print) {
  const { items } = await must(who, "POST", `/api/uploads/${id}/addresses`, { fingerprint: print, parts: [part] });
  const size = statSync(file).size;
  const bytes = Buffer.alloc(Math.min(5 * MIB, size - (part - 1) * 5 * MIB));
  const fd = openSync(file, "r");
  readSync(fd, bytes, 0, bytes.length, (part - 1) * 5 * MIB);
  closeSync(fd);
  const r = await fetch(items[0].url, { method: "PUT", body: bytes, signal: AbortSignal.timeout(60_000) });
  await r.arrayBuffer();
  return { status: r.status, etag: r.headers.get("etag"), url: items[0].url };
}
/** The whole way, as patient as the page: a part and the finish are tried for `patience` seconds. Returns the clip's id. */
export async function upload(who, file, title, { patience = 60 } = {}) {
  const { print, size } = fingerprint(file);
  const opened = await until(`${title}: the upload opens`, patience, async () => {
    const a = await open(who, file, title);
    return a.status === 201 && a.json;
  }, 1000);
  const id = opened.clipId, parts = Math.ceil(size / (5 * MIB));
  let next = 1;
  await Promise.all([0, 1, 2].map(async () => {
    for (let part = next++; part <= parts; part = next++) {
      await until(`${title}: part ${part}`, patience, async () => {
        const sent = await sendPart(who, id, file, part, print).catch(() => null);
        if (sent?.status !== 200) return false;
        await ask(who, "PUT", `/api/uploads/${id}/parts/${part}`, { etag: sent.etag });
        return true;
      }, 1000);
    }
  }));
  await until(`${title}: finish`, patience, async () => (await ask(who, "POST", `/api/uploads/${id}/finish`)).status === 202, 1000);
  return id;
}
export const clip = async (who, id) => (await ask(who, "GET", `/api/clips/${id}`)).json;
export const ended = (who, id, limitS = 240) => until(`clip ${id} ends`, limitS, async () => {
  const c = await clip(who, id);
  return c && ["ready", "refused"].includes(c.status) && c;
}, 500);

export const brokenOff = { count: 0 };
/** Puts a ready clip together again, as the edge serves it: every file of every quality. What is wrong with it, if anything. */
export async function wholeAtTheEdge(who, id) {
  const watch = await must(who, "GET", `/api/clips/${id}/watch`);
  const base = watch.playlistUrl.replace(/[^/]*$/, "");
  const get = async (path) => {
    for (let tries = 1; ; tries++) {
      // No answer at all is asked for again, as a player does; a wrong answer isn't. `brokenOff` says how often it happened.
      const r = await fetch(base + path, { signal: AbortSignal.timeout(20_000) }).catch(() => null);
      const bytes = r && (await r.arrayBuffer().catch(() => null));
      if (r && bytes && r.status !== 200) throw new Error(`${path}: ${r.status}`);
      if (r && bytes) return Buffer.from(bytes);
      brokenOff.count++;
      if (tries === 5) throw new Error(`${path}: no answer from the edge, 5 times`);
      await sleep(1000);
    }
  };
  const master = (await get("master.m3u8")).toString();
  const lists = [...master.matchAll(/^(\d{3}p)\/index\.m3u8$/gm)].map((m) => m[1]);
  if (/URI="sound\/index/.test(master)) lists.push("sound");
  const lengths = {}, media = {};
  for (const list of lists) {
    const text = (await get(`${list}/index.m3u8`)).toString();
    lengths[list] = [...text.matchAll(/#EXTINF:([\d.]+)/g)].reduce((s, m) => s + Number(m[1]), 0);
    const names = [...text.matchAll(/^(\d{5}\.m4s)$/gm)].map((m) => m[1]);
    const bytes = [await get(`${list}/init.mp4`)];
    for (const n of names) bytes.push(await get(`${list}/${n}`));
    media[list] = Buffer.concat(bytes);
  }
  const still = await get("still.jpg");
  return { watch, lists, lengths, media, still };
}
export const ff = (...args) => execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-y", ...args], { stdio: ["ignore", "ignore", "inherit"] });
export const probe = (file, entries, ...more) => execFileSync("ffprobe", ["-v", "error", ...more, "-show_entries", entries, "-of", "json", file], { encoding: "utf8" });
/** Made once, kept in qa/files/odd (git-ignored). */
export function made(file, make) {
  const path = `${FILES}/${file}`;
  if (!existsSync(path)) make(path);
  return path;
}
export const sql = (q) => docker("exec", name("postgres"), "psql", "-U", "postgres", "-d", "videos", "-XqAt", "-F", "\t", "-c", q).split("\n").filter(Boolean).map((l) => l.split("\t"));
/** Seconds from the end of the upload until the clip was ready, or refused. */
export const took = (id) => Number(sql(`SELECT round(extract(epoch FROM coalesce(ready_at, changed_at) - uploaded_at)::numeric, 1) FROM clips WHERE id = '${id}'`)[0][0]);
export const inStorage = (prefix) => {
  const keys = [];
  let token = "";
  do {
    const xml = docker("exec", name("rustfs"), "sh", "-c", `curl -sS --max-time 20 --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/clips?list-type=2&prefix=${prefix}${token && `&continuation-token=${encodeURIComponent(token)}`}"`);
    if (!xml.includes("<ListBucketResult")) throw new Error(`storage didn't list ${prefix}: ${xml.slice(0, 200)}`);
    for (const [, c] of xml.matchAll(/<Contents>(.*?)<\/Contents>/gs)) keys.push({ key: /<Key>(.*?)<\/Key>/.exec(c)[1], bytes: Number(/<Size>(\d+)</.exec(c)[1]) });
    token = /<IsTruncated>true/.test(xml) ? /<NextContinuationToken>(.*?)</.exec(xml)[1] : "";
  } while (token);
  return keys;
};
export const health = async () => (await ask(null, "GET", "/api/system/health")).json;
