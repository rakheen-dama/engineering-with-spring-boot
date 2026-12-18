import assert from "node:assert/strict";
import { test } from "node:test";
import type { Upload } from "../../src/app/types.ts";
import { Announcement, type Announced } from "../../src/logic/announcement.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { PAUSES_MS, sameFile, UploadJob, type Door, type Sent } from "../../src/logic/uploadJob.ts";
import { fingerprint } from "../../src/logic/fingerprint.ts";

// The job against a door and a service made of plain maps: 8 parts of 10 bytes.

const PART = 10;
const file = new Blob([Uint8Array.from({ length: 75 }, (_, i) => i)]);
const problem = (status: number, code: string, more = {}) => new ApiError(status, code, code, null, { code, ...more });

async function world() {
  const print = await fingerprint(file);
  const w = {
    stored: new Map<number, number>(),
    log: [] as string[],
    atOnce: 0,
    mostAtOnce: 0,
    waited: [] as number[],
    clock: 0,
    addressesAsked: [] as number[][],
    finished: false,
    sendWith: null as null | ((part: number, times: number) => Sent | Promise<Sent> | undefined),
    reportWith: null as null | ((part: number) => void),
    finishWith: null as null | (() => void),
    addressesWith: null as null | (() => void),
  };
  const times = new Map<number, number>();
  const state = (): Upload => {
    const all = Array.from({ length: 8 }, (_, i) => i + 1);
    return { clipId: "c", title: "t", summary: "", sizeBytes: file.size, fingerprint: print, partBytes: PART, parts: 8, stored: all.filter((p) => w.stored.has(p)), missing: all.filter((p) => !w.stored.has(p)) };
  };
  const door: Door = {
    async upload() {
      w.log.push("upload");
      if (w.finished) throw problem(409, "upload-finished");
      return state();
    },
    async addresses(_id, given, parts) {
      w.addressesAsked.push(parts);
      w.addressesWith?.();
      assert.equal(given, print);
      return { items: parts.map((part) => ({ part, url: `door?${part}&since=${w.clock}` })), expiresAt: "" };
    },
    async report(_id, part) {
      w.reportWith?.(part);
    },
    async finish() {
      w.log.push("finish");
      w.finishWith?.();
      if (w.stored.size < 8) throw problem(409, "parts-missing", { missing: state().missing });
      w.finished = true;
      return { clipId: "c", status: "uploaded", facts: [] };
    },
    async send(url, bytes, progress, signal) {
      const part = Number(/\?(\d+)/.exec(url)![1]);
      w.mostAtOnce = Math.max(w.mostAtOnce, ++w.atOnce);
      const t = (times.get(part) ?? 0) + 1;
      times.set(part, t);
      w.log.push(`${part}`);
      try {
        progress(bytes.size / 2);
        await new Promise((r) => setImmediate(r));
        if (signal.aborted) return { status: 0, etag: null };
        const instead = await w.sendWith?.(part, t);
        if (instead) return instead;
        w.stored.set(part, bytes.size);
        return { status: 200, etag: `"${part}"` };
      } finally {
        w.atOnce--;
      }
    },
    async pause(ms, signal) {
      w.waited.push(ms);
      await new Promise((r) => setImmediate(r));
      signal.throwIfAborted();
    },
    now: () => w.clock,
  };
  const job = new UploadJob(door, file, "a.mp4", state(), false, () => {});
  const sentParts = () => w.log.filter((l) => /^\d+$/.test(l)).map(Number);
  return { w, job, door, state, sentParts };
}

test("all parts, three at a time, with one ask for their addresses, then finished", async () => {
  const { w, job, sentParts } = await world();
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.deepEqual(sentParts().sort(), [1, 2, 3, 4, 5, 6, 7, 8]);
  assert.equal(w.mostAtOnce, 3);
  assert.equal(w.addressesAsked.length, 1);
  assert.deepEqual([w.stored.get(1), w.stored.get(8)], [10, 5]);
  assert.deepEqual([job.view.sentBytes, job.view.already], [75, null]);
});

test("going on sends what storage hasn't got, and nothing else", async () => {
  const { w, job: _, door, state, sentParts } = await world();
  for (const p of [1, 2, 3, 4]) w.stored.set(p, 10);
  const job = new UploadJob(door, file, "a.mp4", state(), true, () => {});
  assert.equal(job.view.already, 4);
  await job.go();
  assert.deepEqual(sentParts().sort(), [5, 6, 7, 8]);
  assert.deepEqual(w.addressesAsked.flat().sort(), [5, 6, 7, 8]);
});

test("a part that fails is sent again by itself three times, then everything stops and can go on", async () => {
  const { w, job, sentParts } = await world();
  let broken = true;
  w.sendWith = (part) => (part === 2 && broken ? { status: 502, etag: null } : undefined);
  await job.go();
  assert.deepEqual([job.view.phase, job.view.unreached], ["stopped", true]);
  assert.equal(sentParts().filter((p) => p === 2).length, 4);
  assert.deepEqual(w.waited, PAUSES_MS);
  assert.ok(!job.view.parts.includes("sending"));
  broken = false;
  const before = new Set(w.stored.keys());
  w.log.length = 0;
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.equal(w.log[0], "upload", "storage is asked first what it has");
  assert.ok(sentParts().every((p) => !before.has(p)), "nothing that arrived is sent again");
});

test("an address that has run out is asked for again, which isn't a try", async () => {
  const { w, job } = await world();
  w.sendWith = (part, times) => (part === 3 && times <= 2 ? { status: 403, etag: null } : undefined);
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.deepEqual(w.waited, []);
  assert.equal(w.addressesAsked.length, 3);
  assert.equal(w.addressesAsked[1][0], 3);
});

test("addresses older than 50 minutes aren't used any more", async () => {
  const { w, job } = await world();
  w.sendWith = (part) => {
    if (part === 4) w.clock += 51 * 60_000;
    return undefined;
  };
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.equal(w.addressesAsked.length, 2);
});

test("a lost report doesn't matter; one that says storage hasn't got the part sends it again", async () => {
  const { w, job, sentParts } = await world();
  let told = false;
  w.reportWith = (part) => {
    if (part === 1) throw problem(503, "database-unavailable");
    if (part === 5 && !told) {
      told = true;
      throw problem(409, "part-not-stored");
    }
  };
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.deepEqual([1, 5].map((n) => sentParts().filter((p) => p === n).length), [1, 2]);
});

test("finishing: parts storage misses are sent again; storage away stops, and going on finishes", async () => {
  const { w, job, sentParts } = await world();
  let first = true;
  w.finishWith = () => {
    if (first) {
      first = false;
      w.stored.delete(6);
      return;
    }
    if (!away) return;
    throw problem(503, "storage-unavailable");
  };
  let away = true;
  await job.go();
  assert.equal(sentParts().filter((p) => p === 6).length, 2);
  assert.equal(job.view.phase, "stopped");
  assert.equal((job.view.error as ApiError).code, "storage-unavailable");
  away = false;
  await job.go();
  assert.equal(job.view.phase, "done");
});

test("the answer to finishing got lost: asking again finds it finished", async () => {
  const { w, job } = await world();
  w.finishWith = () => {
    w.finished = true;
    throw new ApiError(0, "", "", null);
  };
  await job.go();
  assert.equal(job.view.phase, "stopped");
  await job.go();
  assert.equal(job.view.phase, "done");
});

test("discarded elsewhere, finished elsewhere, another file: no more tries", async () => {
  for (const [code, phase] of [["not-found", "gone"], ["upload-finished", "done"], ["different-file", "stopped"]] as const) {
    const { w, job, sentParts } = await world();
    w.addressesWith = () => {
      throw problem(code === "not-found" ? 404 : 409, code);
    };
    await job.go();
    assert.deepEqual([job.view.phase, sentParts().length, w.waited.length], [phase, 0, 0], code);
  }
});

test("discarding stops what is on its way", async () => {
  const { w, job, sentParts } = await world();
  w.sendWith = (part) => {
    if (part === 3) job.abandon();
    return undefined;
  };
  await job.go();
  assert.equal(job.view.phase, "gone");
  assert.ok(sentParts().length <= 5, "those that were on their way, and no new ones");
  assert.ok(!w.log.includes("finish"));
});

test("the same file, by its size and its print", async () => {
  const { state } = await world();
  assert.equal(await sameFile(file, state()), true);
  assert.equal(await sameFile(new Blob([new Uint8Array(75)]), state()), false);
  assert.equal(await sameFile(new Blob([new Uint8Array(74)]), state()), false);
});

test("one key for every repeat of an announcement, and a new one for anything else", async () => {
  let n = 0;
  const keys: string[] = [];
  let answer: () => Upload = () => ({}) as Upload;
  const announcement = new Announcement(async (_, key) => (keys.push(key), answer()), () => `key-${++n}`);
  const first: Announced = { title: "a", summary: "", sizeBytes: 1, fingerprint: "f" };
  const tried = (a: Announced) => announcement.open(a).catch((e: ApiError) => e.code);
  const fails = (e: ApiError) => () => {
    throw e;
  };
  answer = fails(new ApiError(0, "", "", null));
  await tried(first);
  await tried({ ...first });
  answer = fails(problem(503, "storage-unavailable"));
  await tried(first);
  for (const change of [{ title: "b" }, { summary: "s" }, { sizeBytes: 2 }, { fingerprint: "g" }]) await tried({ ...first, ...change });
  assert.deepEqual(keys, ["key-1", "key-1", "key-1", "key-2", "key-3", "key-4", "key-5"]);
  answer = () => ({}) as Upload;
  await tried(first);
  await tried(first);
  assert.deepEqual(keys.slice(7), ["key-6", "key-7"], "once opened, the same words are another upload");
  answer = fails(new ApiError(0, "", "", null));
  await tried(first);
  answer = fails(problem(404, "not-found"));
  assert.equal(await tried(first), "not-found", "discarded: once more with a new key, and no further");
  assert.deepEqual(keys.slice(9), ["key-8", "key-8", "key-9"]);
  answer = fails(problem(409, "upload-finished"));
  assert.equal(await tried(first), "upload-finished");
  answer = () => ({}) as Upload;
  await tried(first);
  assert.deepEqual(keys.slice(12), ["key-10", "key-11"]);
});
