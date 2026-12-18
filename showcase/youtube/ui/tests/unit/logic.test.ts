// npm test: the logic alone, with Node's own runner, against ../contracts/vectors where there are any.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";
import type { Heard, Limits, Steps } from "../../src/app/types.ts";
import { WatchAddress } from "../../src/logic/address.ts";
import { ApiError } from "../../src/logic/apiError.ts";
import { fingerprint } from "../../src/logic/fingerprint.ts";
import { clock, limit, megabytes, spoken, took } from "../../src/logic/format.ts";
import { EVERY_MS, heard, nothingSaved, Reporter, type Report } from "../../src/logic/positions.ts";
import { nothingSeen, outage, said, seen, STARTS_WHEN_BACK, statusWord, STORAGE_AWAY } from "../../src/logic/saying.ts";
import { nothingShown, paint, shownUntil, type Stretch } from "../../src/logic/trail.ts";
import { alreadyHere, looksRefused, partRange, partStates, wantAddresses, whatsWrong } from "../../src/logic/uploadPlan.ts";

const vectors = (name: string) => JSON.parse(readFileSync(path.resolve(import.meta.dirname, "../../../contracts/vectors", name), "utf8"));
const brief = (trail: Stretch[]) => trail.map((s) => `${s.quality} ${s.from}-${s.to}`).join(", ");
const limits: Limits = { fileBytes: 500 * 2 ** 20, clipSeconds: 600, unfinished: 3, width: 1920, height: 1080 };

test("the fingerprint is the contract's", async () => {
  for (const { sizeBytes, fingerprint: expected } of vectors("fingerprint.json").cases) {
    const bytes = Uint8Array.from({ length: sizeBytes }, (_, i) => (i * 31 + Math.floor(i / 65536)) % 251);
    assert.equal(await fingerprint(new Blob([bytes])), expected, `${sizeBytes} bytes`);
  }
});

test("words for times and sizes", () => {
  assert.deepEqual([0, 59.99, 72.4, 600, 3725].map(clock), ["0:00", "0:59", "1:12", "10:00", "1:02:05"]);
  assert.equal(spoken(61), "1 minute 1 second");
  assert.equal(spoken(0), "0 seconds");
  assert.deepEqual([500 * 2 ** 20, 5 * 2 ** 30, 250_000_000].map(limit), ["500 MB", "5 GB", "250 MB"]);
  assert.deepEqual([1, 41_234_567].map(megabytes), ["1 byte", "41.2 MB"]);
  assert.deepEqual([140, 4900, 72_000].map(took), ["140 ms", "4.9 s", "1 min 12 s"]);
});

// ── The trail ──

test("the trail joins stretches of one quality, and a second look replaces the first", () => {
  let t = paint([], "720p", 0, 4);
  t = paint(t, "720p", 4.02, 8);
  assert.equal(brief(t), "720p 0-8");
  t = paint(t, "240p", 2, 5);
  assert.equal(brief(t), "720p 0-2, 240p 2-5, 720p 5-8");
  t = paint(t, "720p", 1, 6);
  assert.equal(brief(t), "720p 0-8");
  assert.equal(paint(t, "240p", 5, 5), t);
});

test("only what was played is on the trail, in the quality that was on the screen", () => {
  let s = shownUntil(nothingShown, 0, "240p", true);
  for (const [time, quality] of [[0.25, "240p"], [4, "720p"], [6, "720p"]] as const) s = shownUntil(s, time, quality);
  assert.equal(brief(s.trail), "240p 0-4, 720p 4-6");
  s = shownUntil(s, 40, "720p", true); // a jump
  s = shownUntil(s, 41, "720p");
  assert.equal(brief(s.trail), "240p 0-4, 720p 4-6, 720p 40-41");
  s = shownUntil(s, 10, "720p", true); // back
  s = shownUntil(s, 11, null); // nothing known about the picture yet
  s = shownUntil(s, 12, "480p");
  assert.equal(brief(s.trail), "240p 0-4, 720p 4-6, 720p 10-11, 720p 40-41");
});

// ── Positions ──

const answer = (result: Heard["result"], position = 0): Heard => ({ result, position, facts: [] });

test("not being saved: from the first report that fails until one is saved, whatever order the answers come in", () => {
  let s = heard(nothingSaved, 1, answer("saved"));
  s = heard(s, 2, null);
  assert.equal(s.failing, true);
  s = heard(s, 4, answer("saved"));
  assert.equal(s.failing, false);
  assert.equal(heard(s, 3, null).failing, false, "an old failure says nothing about now");
  s = heard(s, 5, null);
  assert.equal(heard(s, 4, answer("late")).failing, true);
  s = heard(s, 6, answer("superseded", 71));
  assert.deepEqual([s.failing, s.superseded], [false, { position: 71 }]);
  assert.equal(heard(s, 7, answer("saved")), s, "it stays so for this viewing");
});

function reporter(t: { mock: typeof test.mock }, answers: (r: Report) => Promise<Heard> = async () => answer("saved")) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const sent: (Report & { keepalive: boolean })[] = [];
  const mine = new Reporter(12, (r, keepalive) => (sent.push({ ...r, keepalive }), answers(r)), () => {});
  return { mine, sent, orders: () => sent.map((s) => `${s.order}@${s.position}`).join(" "), pass: async (ms: number) => (t.mock.timers.tick(ms), await settled()) };
}
const settled = async () => {
  for (let i = 0; i < 20; i++) await Promise.resolve();
};

test("reports count from 1 within their viewing, every 5 s while playing and at each pause and jump", async (t) => {
  const { mine, sent, orders, pass } = reporter(t);
  let at = 0;
  mine.playing(() => at);
  for (at of [5, 10]) await pass(EVERY_MS);
  mine.stopped();
  mine.report("pause", 12.3456789);
  await pass(60_000);
  mine.report("jump", 3);
  assert.equal(orders(), "1@5 2@10 3@12.346 4@3");
  assert.ok(sent.every((s) => s.viewing === 12 && !s.keepalive));
});

test("the end, and hiding a paused page, don't report the same place again; a failed report is made good", async (t) => {
  let fails = false;
  const { mine, orders, sent } = reporter(t, async () => {
    if (fails) throw new ApiError(503, "", "", null, { code: "positions-unavailable" });
    return answer("saved");
  });
  mine.report("pause", 90);
  await settled();
  mine.report("end", 90);
  mine.report("hidden", 90);
  assert.equal(orders(), "1@90");
  fails = true;
  mine.report("jump", 20);
  await settled();
  mine.report("hidden", 20);
  assert.equal(orders(), "1@90 2@20 3@20");
  assert.equal(sent[2].keepalive, true);
});

test("superseded: no more reports", async (t) => {
  const { mine, orders, pass } = reporter(t, async () => answer("superseded", 71));
  mine.playing(() => 50);
  await pass(EVERY_MS);
  assert.deepEqual(mine.saving.superseded, { position: 71 });
  await pass(EVERY_MS * 3);
  mine.report("pause", 50);
  assert.equal(orders(), "1@50");
});

// ── The address ──

test("each request gets the newest token, and one refusal fetches one new address", async () => {
  let fetched = 0;
  const first = "http://edge/v/old/100/clip/";
  const address = new WatchAddress(`${first}master.m3u8`, async () => `http://edge/v/new${++fetched}/200/clip/master.m3u8`);
  assert.equal(await address.current(`${first}720p/00000.m4s`), `${first}720p/00000.m4s`);
  await address.current(`${first}sound/00000.m4s`);
  address.refused(`${first}720p/00000.m4s`);
  address.refused(`${first}sound/00000.m4s`);
  assert.equal(await address.current(`${first}720p/00000.m4s`), "http://edge/v/new1/200/clip/720p/00000.m4s");
  address.refused(`${first}sound/00000.m4s`); // refused with the old one, after the new one had come
  assert.equal(fetched, 1);
  address.refused(`${first}720p/00000.m4s`);
  await address.current(first);
  assert.equal(fetched, 2);
});

// ── Uploading: the plan ──

test("parts: 5 MiB each but the last, and what storage has is done", () => {
  const MIB = 2 ** 20;
  assert.deepEqual(partRange(1, 40_000_000, 5 * MIB), [0, 5 * MIB]);
  assert.deepEqual(partRange(8, 40_000_000, 5 * MIB), [35 * MIB, 40_000_000]);
  assert.deepEqual(partStates({ parts: 4, stored: [1, 3] }), ["sent", "waiting", "sent", "waiting"]);
  assert.equal(alreadyHere(4, 8), "4 of 8 parts are already here.");
});

test("addresses: the part that needs one first, at most 20 at a time, none twice", () => {
  const waiting = Array.from({ length: 30 }, (_, i) => i + 5);
  const asked = wantAddresses(7, waiting, (p) => p < 10);
  assert.equal(asked.length, 20);
  assert.deepEqual(asked.slice(0, 3), [7, 10, 11]);
  assert.equal(new Set(asked).size, 20);
});

test("what is wrong with an upload is said before anything is sent", () => {
  const good = { title: " Centring ", summary: "" };
  assert.deepEqual(whatsWrong({ size: 1 }, good, limits), {});
  assert.deepEqual(Object.keys(whatsWrong(null, { title: "  ", summary: "x".repeat(201) }, limits)), ["file", "title", "summary"]);
  assert.match(whatsWrong({ size: 600_000_000 }, good, limits).file!, /larger than 500 MB/);
  assert.deepEqual(whatsWrong({ size: limits.fileBytes }, good, limits), {});
  assert.match(whatsWrong({ size: 0 }, good, limits).file!, /empty/);
  assert.match(whatsWrong({ size: 1 }, { title: "x".repeat(101), summary: "" }, limits).title!, /At most 100/);
  assert.equal(looksRefused({ seconds: 600.4, width: 1080, height: 1920 }, limits), null);
  assert.match(looksRefused({ seconds: 660, width: 1, height: 1 }, limits)!, /11:00 long/);
  assert.match(looksRefused({ seconds: 5, width: 4000, height: 3000 }, limits)!, /4000 × 3000/);
});

// ── What the page says ──

const steps = { pieces: { total: 45, done: 7, tries: 9 }, trouble: null, facts: [] } as unknown as Steps;
const error = (status: number, code?: string, service?: string) => new ApiError(status, "t", "d", null, { code, service });

test("the piece map survives an outage, and the page says which one it is", () => {
  let s = seen(nothingSeen, null, error(404, "not-found"));
  assert.deepEqual([s, outage("uploaded", s)], [nothingSeen, null]);
  assert.match(outage("uploaded", seen(s, null, error(502)))!.text, new RegExp(STARTS_WHEN_BACK));
  s = seen(s, steps, null);
  s = seen(s, null, error(503, "temporal-unavailable"));
  assert.equal(s.steps, steps);
  assert.match(outage("processing", s)!.text, /^Processing isn't answering/);
  assert.equal(seen(s, null, error(0)).away, true, "no answer at all is an outage too");
  const trouble = { ...steps, trouble: { what: "storage" as const, since: "", nextTryAt: null } };
  assert.deepEqual(outage("processing", seen(s, trouble, null)), { testId: "storage-away", text: STORAGE_AWAY });
  assert.equal(outage("ready", s), null);
  assert.equal(statusWord({ status: "processing" }, steps).text, "Processing, 7 of 45 pieces");
});

test("every code of the contract has something to say, and those a person can meet a sentence of their own", () => {
  const readme = readFileSync(path.resolve(import.meta.dirname, "../../../contracts/README.md"), "utf8");
  const table = readme.slice(readme.indexOf("## Error codes"), readme.indexOf("## When something is down"));
  const codes = [...table.matchAll(/^\| `([a-z-]+)` \| (\d+) /gm)].map(([, code, status]) => [code, Number(status)] as const);
  assert.ok(codes.length > 20);
  for (const [code, status] of codes) assert.match(said(error(status, code)), /^[A-Z].+[.]$|^d$/, code);
  for (const code of ["storage-unavailable", "database-unavailable", "positions-unavailable", "temporal-unavailable", "busy", "too-many-unfinished", "different-file", "upload-finished", "parts-missing", "makers-only", "not-found"])
    assert.notEqual(said(error(500, code)), said(error(500)), code);
  assert.match(said(error(502, "upstream-unavailable", "processing-service")), /^Processing can't be reached/);
});
