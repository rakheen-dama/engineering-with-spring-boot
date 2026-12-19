// What the scripts here and in exploratory/ share: the app from outside.
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { readdirSync, readFileSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";

const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";
const files = `${import.meta.dirname}/../files`;

export const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], maxBuffer: 1 << 27 }).trim();

/** The public API as Tomas, whose clips these are. */
export const api = async (method, path, body) => {
  const r = await fetch(`${BASE_URL}${path}`, {
    method, signal: AbortSignal.timeout(15_000), headers: { "X-Acting-As": "tomas", ...(body ? { "Content-Type": "application/json" } : {}) }, body: body && JSON.stringify(body),
  });
  if (!r.ok) throw new Error(`${method} ${path}: ${r.status}`);
  return r.status === 204 ? null : r.json();
};
export const until = async (what, limit, fn) => {
  const began = Date.now();
  while (Date.now() - began < limit * 1000) {
    const value = await fn().catch(() => null);
    if (value) return value;
    await sleep(200);
  }
  throw new Error(`not within ${limit} s: ${what}`);
};

/** One of the files the journeys make (npm run checks), by the beginning of its name. */
const testFile = (name) => readFileSync(`${files}/${readdirSync(files).find((f) => f.startsWith(`${name}-`) && f.endsWith(".mp4"))}`);

/** Announces a file and sends its parts through the door, one after the other, as the page does; not yet finished. `took` hears how long each part took. */
export async function sendFile(name, title, took = () => {}) {
  const file = testFile(name);
  const MIB = 1 << 20;
  const fingerprint = createHash("sha256").update(`${file.length}\n`).update(file.subarray(0, MIB)).update(file.subarray(-MIB)).digest("hex");
  const { clipId, parts, partBytes } = await api("POST", "/api/uploads", { title, summary: "", sizeBytes: file.length, fingerprint });
  for (let part = 1; part <= parts; part++) {
    const { items } = await api("POST", `/api/uploads/${clipId}/addresses`, { fingerprint, parts: [part] });
    const began = Date.now();
    const sent = await fetch(items[0].url, { method: "PUT", body: file.subarray((part - 1) * partBytes, part * partBytes), signal: AbortSignal.timeout(60_000) });
    if (sent.status !== 200) throw new Error(`part ${part}: ${sent.status}`);
    took(Date.now() - began);
  }
  return clipId;
}

/** The clip of 60 s that the journeys use, uploaded. */
export async function uploadSixty() {
  const clipId = await sendFile("sixty", "QA load, sixty seconds");
  await api("POST", `/api/uploads/${clipId}/finish`);
  return clipId;
}

export const steps = (clip) => api("GET", `/api/clips/${clip}/steps`);

/** In psql, as its administrator: rows of columns, as text. */
export const sql = (query) => docker("exec", "showcase-youtube-postgres-1", "psql", "-U", "postgres", "-d", "videos", "-XqAt", "-F", "\t", "-v", "ON_ERROR_STOP=1", "-c", query)
  .split("\n").filter(Boolean).map((line) => line.split("\t"));
