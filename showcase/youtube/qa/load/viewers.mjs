// A load check, not a journey: many viewers open clips and report where they are, as the page does, through the gateway.
// No video is fetched. It looks for lost or wrong answers, not for a number of requests a second.
//
//   node load/viewers.mjs [viewers=200] [seconds=60] [pause=5]        pause: seconds between two reports of one viewer
//
// The app must be up with a few ready clips. It moves the saved positions of Ines and Wil, and nothing else.
// What it checks, and ends with 1 if one fails:
//   - every answer is the one the contract promises: 201 for a viewing, 200 for a report, or 503 `busy` with Retry-After
//     (and the codes named in ALSO, separated by commas, when something is taken away meanwhile: load/outage.mjs);
//   - no viewing number is given twice;
//   - afterwards the saved position of each person and clip is the last one saved by the newest viewing (positions.md).
// There are only two learners, so many viewers are the same person on the same clip: all but the newest are told
// `superseded`, which is right, and a viewer that hears it opens the clip again, like somebody pressing "Go on here".
import { setTimeout as sleep } from "node:timers/promises";

const [viewers, seconds, pause] = [200, 60, 5].map((normal, i) => Number(process.argv[2 + i] ?? normal));
const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";
const people = ["ines", "wil"];
const later = new Set(["busy", ...(process.env.ALSO ?? "").split(",").filter(Boolean)]);

const times = {}; // by kind of call: milliseconds
const answers = {}; // by kind of call: how often each answer
const wrong = [];

async function call(kind, person, method, path, body) {
  const began = performance.now();
  let status = 0, json = {}, comeBack = false;
  try {
    const r = await fetch(`${BASE_URL}${path}`, {
      method, headers: { "X-Acting-As": person, ...(body ? { "Content-Type": "application/json" } : {}) },
      body: body && JSON.stringify(body), signal: AbortSignal.timeout(12_000),
    });
    status = r.status;
    json = await r.json().catch(() => ({}));
    comeBack = later.has(json.code) && (status === 503 ? r.headers.has("retry-after") : [502, 504].includes(status));
    if (!r.ok && !comeBack) wrong.push(`${kind}: ${status} ${json.code ?? ""}`);
  } catch (e) {
    wrong.push(`${kind}: ${e.name}`);
  }
  (times[kind] ??= []).push(performance.now() - began);
  const said = json.result ?? (comeBack ? json.code : String(status));
  (answers[kind] ??= {})[said] = (answers[kind][said] ?? 0) + 1;
  return { ok: status === 200 || status === 201, body: json };
}

const given = new Set();
const newest = new Map(); // person and clip -> the newest viewing that saved something, and what
const key = (person, clip) => `${person} ${clip}`;

async function open(person, clip) {
  const { ok, body } = await call("open a clip", person, "POST", `/api/clips/${clip.id}/viewings`);
  if (!ok) return null;
  if (given.has(body.viewing)) wrong.push("a viewing number was given twice");
  given.add(body.viewing);
  return { viewing: body.viewing, order: 0 };
}

async function viewer(number, clips, until) {
  const [person, clip] = [people[number % people.length], clips[Math.floor(number / people.length) % clips.length]];
  await sleep(Math.random() * Math.min(pause * 1000, until - Date.now())); // they don't all press play in one moment
  let viewing = null;
  let position = 3 + Math.random() * (clip.lengthSeconds / 2);
  while (Date.now() < until) {
    viewing ??= await open(person, clip);
    if (viewing) {
      position = Math.min(position + pause, clip.lengthSeconds - 6);
      const report = { viewing: viewing.viewing, order: ++viewing.order, position: Math.round(position * 1000) / 1000 };
      const { ok, body } = await call("report a position", person, "PUT", `/api/clips/${clip.id}/position`, report);
      if (ok && body.result === "saved") {
        const last = newest.get(key(person, clip.id));
        if (!last || last.viewing <= report.viewing) newest.set(key(person, clip.id), report);
      }
      if (ok && body.result === "late") wrong.push("a viewer that waits for each answer was told it is late");
      if (ok && body.result === "superseded") viewing = null;
    }
    await sleep(pause * 1000 * (0.9 + Math.random() * 0.2));
  }
}

const shelf = await call("look at the shelf", "ines", "GET", "/api/shelf");
const clips = (shelf.body.benches ?? []).flatMap((b) => b.clips).filter((c) => c.lengthSeconds >= 12).slice(0, 12); // as many as /api/positions lists
if (!clips.length) {
  console.error(`No ready clip of 12 s or more at ${BASE_URL}`);
  process.exit(2);
}
console.log(`${viewers} viewers, ${clips.length} clips, ${seconds} s, a report every ${pause} s each`);
const until = Date.now() + seconds * 1000;
await Promise.all(Array.from({ length: viewers }, (_, i) => viewer(i, clips, until)));

for (const person of people) {
  const { body } = await call("where they left off", person, "GET", "/api/positions");
  for (const clip of clips) {
    const last = newest.get(key(person, clip.id));
    const saved = body.items?.find((i) => i.clip.id === clip.id)?.position;
    if (last && (saved === undefined || Math.abs(saved - last.position) > 0.01)) wrong.push(`the saved position is ${saved}, the newest viewing's last one ${last.position}`);
  }
}

const at = (sorted, share) => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * share))].toFixed(0);
console.table(Object.fromEntries(Object.entries(times).map(([kind, all]) => {
  const sorted = all.sort((a, b) => a - b);
  return [kind, { calls: all.length, "median ms": at(sorted, 0.5), "p95 ms": at(sorted, 0.95), "slowest ms": at(sorted, 1), answers: Object.entries(answers[kind]).map(([k, n]) => `${n} ${k}`).join(", ") }];
})));
const counted = Object.entries(Object.groupBy(wrong, (w) => w)).map(([w, all]) => `${all.length} x ${w}`);
console.log(counted.length ? `WRONG:\n  ${counted.slice(0, 20).join("\n  ")}` : `nothing wrong: ${given.size} viewings, ${newest.size} positions checked`);
process.exit(counted.length ? 1 : 0);
