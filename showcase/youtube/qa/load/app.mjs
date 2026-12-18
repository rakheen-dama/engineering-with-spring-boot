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

/** The clip of 60 s that the journeys use (npm run checks makes it), uploaded as the page does it. */
export async function uploadSixty() {
  const file = readFileSync(`${files}/${readdirSync(files).find((f) => /^sixty-.*\.mp4$/.test(f))}`);
  const MIB = 1 << 20;
  const fingerprint = createHash("sha256").update(`${file.length}\n`).update(file.subarray(0, MIB)).update(file.subarray(-MIB)).digest("hex");
  const { clipId, parts, partBytes } = await api("POST", "/api/uploads", { title: "QA load, sixty seconds", summary: "", sizeBytes: file.length, fingerprint });
  for (let part = 1; part <= parts; part++) {
    const { items } = await api("POST", `/api/uploads/${clipId}/addresses`, { fingerprint, parts: [part] });
    const sent = await fetch(items[0].url, { method: "PUT", body: file.subarray((part - 1) * partBytes, part * partBytes), signal: AbortSignal.timeout(60_000) });
    if (sent.status !== 200) throw new Error(`part ${part}: ${sent.status}`);
  }
  await api("POST", `/api/uploads/${clipId}/finish`);
  return clipId;
}

export const steps = (clip) => api("GET", `/api/clips/${clip}/steps`);
