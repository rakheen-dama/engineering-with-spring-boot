import assert from "node:assert/strict";
import { test } from "node:test";
import type { Draft, NewDraft, Upload } from "../../src/app/types.ts";
import { Announcement } from "../../src/logic/announcement.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { fingerprint } from "../../src/logic/fingerprint.ts";
import { Lanes } from "../../src/logic/lanes.ts";
import { FileGone, PAUSES_MS, sameFile, UploadJob, type Door, type Sent } from "../../src/logic/uploadJob.ts";

// The job against a door and a service made of plain maps: 8 parts of 10 bytes.

const PART = 10;
const file = new Blob([Uint8Array.from({ length: 75 }, (_, i) => i)]);
const problem = (status: number, code: string, more = {}) => new ApiError(status, { code, ...more });
const tick = () => new Promise((r) => setImmediate(r));

async function world(lanes = new Lanes(3)) {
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
    return { draftId: "d", sizeBytes: file.size, fingerprint: print, partBytes: PART, parts: 8, stored: all.filter((p) => w.stored.has(p)), missing: all.filter((p) => !w.stored.has(p)) };
  };
  const door: Door = {
    async upload() {
      w.log.push("upload");
      if (w.finished) throw problem(409, "draft-finished");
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
      return { id: "d", status: "uploaded" } as Draft;
    },
    async send(url, bytes, progress, signal) {
      const part = Number(/\?(\d+)/.exec(url)![1]);
      w.mostAtOnce = Math.max(w.mostAtOnce, ++w.atOnce);
      const t = (times.get(part) ?? 0) + 1;
      times.set(part, t);
      w.log.push(`${part}`);
      try {
        progress(bytes.size / 2);
        await tick();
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
      await tick();
      signal.throwIfAborted();
    },
    now: () => w.clock,
  };
  const job = new UploadJob(door, lanes, file, "a.mp4", state(), () => {});
  const sentParts = () => w.log.filter((l) => /^\d+$/.test(l)).map(Number);
  return { w, job, door, lanes, state, sentParts };
}

test("parts: all of them, three at a time, one ask for their addresses, then finished", async () => {
  const { w, job, sentParts } = await world();
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.deepEqual(sentParts().sort(), [1, 2, 3, 4, 5, 6, 7, 8]);
  assert.equal(w.mostAtOnce, 3);
  assert.equal(w.addressesAsked.length, 1);
  assert.deepEqual([w.stored.get(1), w.stored.get(8)], [10, 5]);
  assert.equal(job.view.sentBytes, 75);
});

test("parts: three at a time whatever the number of files, and a small one isn't kept waiting for a large one", async () => {
  const lanes = new Lanes(3);
  const [a, b] = [await world(lanes), await world(lanes)];
  let most = 0;
  const count = () => void (most = Math.max(most, a.w.atOnce + b.w.atOnce));
  let aHad = 8;
  for (const p of [1, 2, 3, 4, 5, 6]) b.w.stored.set(p, 10); // two parts left
  const small = new UploadJob(b.door, lanes, file, "b.mp4", b.state(), () => {});
  a.w.sendWith = b.w.sendWith = () => (count(), undefined);
  const first = a.job.go();
  await tick();
  await Promise.all([first, small.go().then(() => (aHad = a.w.stored.size))]);
  assert.deepEqual([a.job.view.phase, small.view.phase, most], ["done", "done", 3]);
  assert.ok(aHad <= 4, `the small one was done while the large one still had half of its parts to send, not after ${aHad}`);
});

test("parts: going on sends what storage hasn't got, and nothing else", async () => {
  const { w, door, lanes, state, sentParts } = await world();
  for (const p of [1, 2, 3, 4]) w.stored.set(p, 10);
  const job = new UploadJob(door, lanes, file, "a.mp4", state(), () => {});
  await job.go();
  assert.deepEqual(sentParts().sort(), [5, 6, 7, 8]);
  assert.deepEqual(w.addressesAsked.flat().sort(), [5, 6, 7, 8]);
});

test("parts: one that fails is sent again by itself three times, then everything stops and can go on", async () => {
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

test("parts: a file that can't be read any more is no outage: no more tries, and it says so", async () => {
  const { w, door, lanes, state, sentParts } = await world();
  const gone = { size: file.size, slice: () => ({ size: PART, arrayBuffer: async () => Promise.reject(new DOMException("changed", "NotReadableError")) }) } as unknown as Blob;
  w.sendWith = () => ({ status: 0, etag: null });
  const job = new UploadJob(door, lanes, gone, "a.mp4", state(), () => {});
  await job.go();
  assert.deepEqual([job.view.phase, job.view.unreached, job.view.error instanceof FileGone], ["stopped", false, true]);
  assert.deepEqual([w.waited, sentParts().length <= 3], [[], true]);
});

test("parts: a pause between tries keeps no lane from another file", async () => {
  const { w, job, door, lanes } = await world();
  const other = await world(lanes);
  w.sendWith = (part, times) => ([1, 2, 3].includes(part) && times === 1 ? { status: 0, etag: null } : undefined);
  const pauses: (() => void)[] = [];
  door.pause = () => new Promise((r) => pauses.push(r));
  const going = job.go();
  for (let i = 0; i < 50 && pauses.length < 3; i++) await tick();
  void other.job.go();
  for (let i = 0; i < 50 && other.job.view.phase !== "done"; i++) await tick();
  const [paused, meanwhile] = [pauses.length, other.job.view.phase];
  pauses.forEach((go) => go());
  await going;
  assert.deepEqual([paused, meanwhile, job.view.phase], [3, "done", "done"]);
});

test("parts: an address that has run out is asked for again, which isn't a try", async () => {
  const { w, job } = await world();
  w.sendWith = (part, times) => (part === 3 && times <= 2 ? { status: 403, etag: null } : undefined);
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.deepEqual(w.waited, []);
  assert.equal(w.addressesAsked.length, 3);
  assert.equal(w.addressesAsked[1][0], 3);
});

test("parts: addresses older than 50 minutes aren't used any more", async () => {
  const { w, job } = await world();
  w.sendWith = (part) => {
    if (part === 4) w.clock += 51 * 60_000;
    return undefined;
  };
  await job.go();
  assert.equal(job.view.phase, "done");
  assert.equal(w.addressesAsked.length, 2);
});

test("parts: a lost report doesn't matter; one that says storage hasn't got the part sends it again", async () => {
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

test("finish: parts storage misses are sent again", async () => {
  const { w, job, sentParts } = await world();
  let first = true;
  w.finishWith = () => {
    if (first) w.stored.delete(6);
    first = false;
  };
  await job.go();
  assert.equal(sentParts().filter((p) => p === 6).length, 2);
  assert.equal(job.view.phase, "done");
});

test("finish: asked again by itself until it is answered, with growing pauses, and nothing is sent twice", async () => {
  const { w, job, sentParts } = await world();
  const outages = [problem(503, "busy"), new ApiError(0), problem(502, "upstream-unavailable"), ...Array.from({ length: 6 }, () => problem(503, "storage-unavailable"))];
  const phases = new Set<string>();
  w.finishWith = () => {
    phases.add(job.view.phase);
    const e = outages.shift();
    if (e) throw e;
  };
  await job.go();
  assert.deepEqual([job.view.phase, job.view.error, [...phases]], ["done", null, ["finishing"]]);
  assert.deepEqual(w.waited, [1000, 2000, 4000, 8000, 16_000, 30_000, 30_000, 30_000, 30_000], "no storm, however long it takes");
  assert.equal(sentParts().length, 8);
});

test("finish: it ends when the draft is known to be over, and then asks no more", async () => {
  const { w, job } = await world();
  w.finishWith = () => {
    if (w.log.filter((l) => l === "finish").length === 3) job.over();
    throw new ApiError(0);
  };
  await job.go();
  await tick();
  assert.deepEqual([job.view.phase, job.view.error, w.log.filter((l) => l === "finish").length], ["done", null, 3]);
});

test("finish: discarded elsewhere is an answer", async () => {
  const { w, job } = await world();
  w.finishWith = () => {
    throw problem(404, "not-found");
  };
  await job.go();
  assert.deepEqual([job.view.phase, w.waited], ["gone", []]);
});

test("finish: when the network is back it doesn't wait for its turn", async () => {
  const { w, job, door } = await world();
  let times = 0;
  w.finishWith = () => {
    if (++times < 3) throw new ApiError(0);
  };
  door.pause = (_ms, signal) => new Promise((_, no) => signal.addEventListener("abort", () => no(signal.reason), { once: true }));
  const going = job.go();
  for (let i = 0; i < 50 && times < 2; i++) {
    await tick();
    job.hurry();
  }
  await tick();
  job.hurry();
  await going;
  assert.deepEqual([job.view.phase, times], ["done", 3]);
});

test("parts: discarded elsewhere, finished elsewhere, another file: no more tries", async () => {
  for (const [code, phase] of [["not-found", "gone"], ["draft-finished", "done"], ["different-file", "stopped"]] as const) {
    const { w, job, sentParts } = await world();
    w.addressesWith = () => {
      throw problem(code === "not-found" ? 404 : 409, code);
    };
    await job.go();
    assert.deepEqual([job.view.phase, sentParts().length, w.waited.length], [phase, 0, 0], code);
  }
});

test("parts: discarding stops what is on its way, and gives its lanes back", async () => {
  const { w, job, lanes, sentParts } = await world();
  w.sendWith = (part) => {
    if (part === 3) job.abandon();
    return undefined;
  };
  await job.go();
  assert.equal(job.view.phase, "gone");
  assert.ok(sentParts().length <= 5, "those that were on their way, and no new ones");
  assert.ok(!w.log.includes("finish"));
  const next = await world(lanes);
  await next.job.go();
  assert.equal(next.job.view.phase, "done");
});

test("the same file, by its size and its print", async () => {
  const { state } = await world();
  assert.equal(await sameFile(file, state()), true);
  assert.equal(await sameFile(new Blob([new Uint8Array(75)]), state()), false);
  assert.equal(await sameFile(new Blob([new Uint8Array(74)]), state()), false);
});

// ── The key (gap 1) ──

test("key: a new one for each press, and the same until an answer has come", async () => {
  let n = 0;
  const keys: string[] = [];
  let answer: () => Draft = () => ({}) as Draft;
  let began: (() => void) | null = null;
  let seen = false;
  const announcement = new Announcement(async (_, key) => (keys.push(key), answer()), () => `key-${++n}`);
  const first: NewDraft = { kind: "photo", caption: "a", sizeBytes: 1, fingerprint: "f" };
  const press = (a: NewDraft) => announcement.open(a, async (_, repeated) => void (seen = repeated, began?.())).then(() => seen, (e: ApiError) => e.code);
  const fails = (e: ApiError) => () => {
    throw e;
  };
  const taken = () => keys.splice(0);

  answer = fails(new ApiError(0));
  await press(first);
  await press({ ...first });
  answer = fails(problem(503, "storage-unavailable"));
  await press(first);
  answer = fails(problem(502, "upstream-unavailable"));
  await press(first);
  answer = () => ({}) as Draft;
  assert.equal(await press(first), true, "it may have been there already");
  assert.deepEqual(taken(), ["key-1", "key-1", "key-1", "key-1", "key-1"]);

  assert.equal(await press(first), false);
  assert.equal(await press(first), false);
  assert.deepEqual(taken(), ["key-2", "key-3"], "answered: the same words are another post");

  answer = fails(new ApiError(0));
  for (const change of [{}, { caption: "b" }, { kind: "video" as const }, { sizeBytes: 2 }, { fingerprint: "g" }]) await press({ ...first, ...change });
  assert.deepEqual(taken(), ["key-4", "key-5", "key-6", "key-7", "key-8"], "another post has another key");

  answer = fails(problem(409, "too-many-drafts"));
  await press(first);
  await press(first);
  assert.deepEqual(taken(), ["key-9", "key-10"], "a no is an answer");

  answer = fails(new ApiError(0));
  await press(first);
  answer = fails(problem(404, "not-found"));
  assert.equal(await press(first), "not-found", "discarded meanwhile: once more with a new key, and no further");
  assert.deepEqual(taken(), ["key-11", "key-11", "key-12"]);

  answer = () => ({}) as Draft;
  began = fails(problem(503, "storage-unavailable"));
  assert.equal(await press(first), "storage-unavailable");
  began = null;
  assert.equal(await press(first), true);
  assert.deepEqual(taken(), ["key-13", "key-13"], "announced, but not begun: the same one");
});
