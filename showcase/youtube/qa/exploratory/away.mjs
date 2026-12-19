// Each part stopped (refuses) or paused (hangs) for a while, in the middle of everything at once: a clip of 60 s is being transcoded, another maker is
// in the middle of an upload of 40 MB, and Ines watches and reports where she is. What everybody was told, how long until it works again, and
// whether anything was lost.
//
//   node exploratory/away.mjs <pause|stop|kill> <seconds> <service …>       nothing else running
import { readdirSync } from "node:fs";
import { ask, clip, ended, health, kill, must, pause, randomUUID, say, sleep, sql, start, stop, unpause, until, upload, fingerprint, open, sendPart } from "./mischief-tools.mjs";

const [how, secondsText, ...services] = process.argv.slice(2);
const seconds = Number(secondsText);
const FILES = `${import.meta.dirname}/../files`;
const file = (n) => `${FILES}/${readdirSync(FILES).find((f) => f.startsWith(n))}`;
const [sixty, forty] = [file("sixty-"), file("forty-megabytes-")];
const watched = sql("SELECT id FROM clips WHERE status = 'ready' AND length_seconds >= 60 ORDER BY ready_at LIMIT 1")[0][0];
let failures = 0;

for (const service of services) {
  const label = `${service}, ${how} for ${seconds} s`;
  const C = await upload("mara", sixty, `QA away: ${label}`);
  await until("5 pieces are done", 120, async () => (await ask("mara", "GET", `/api/clips/${C}/steps`)).json?.pieces?.done >= 5);
  let uploaded = null, trouble = null;
  const other = uploadSlowly("tomas", forty, `QA away, upload: ${label}`).then((id) => (uploaded = id), (e) => (trouble = e.message));
  await sleep(1500);
  const playlist = (await must("ines", "GET", `/api/clips/${watched}/watch`)).playlistUrl;
  const viewing = (await must("ines", "POST", `/api/clips/${watched}/viewings`)).viewing;
  let order = 0, going = true, acknowledged = null, newest = 0;
  const told = {};
  const note = (what, a) => {
    const t = (told[what] ??= { slowest: 0, answers: {}, lastBad: 0 });
    t.slowest = Math.max(t.slowest, a.ms);
    const key = a.status >= 200 && a.status < 300 ? "ok" : `${a.status} ${a.code}`;
    t.answers[key] = (t.answers[key] ?? 0) + 1;
    const fine = key === "ok" || (what === "steps" && a.status === 404);
    if (!fine) t.lastBad = Date.now();
    t.last = fine;
    if (a.status === 500 || (a.status === 0 && service !== "gateway" && !(service === "edge" && what === "edge"))) (failures++, say(`     WRONG ${what}: ${key} after ${a.ms} ms, trace ${a.trace}`));
  };
  const loop = async (what, every, fn) => {
    while (going) {
      const at = Date.now();
      note(what, await fn());
      await sleep(Math.max(0, every - (Date.now() - at)));
    }
  };
  const loops = [
    loop("shelf", 1000, () => ask("ines", "GET", "/api/shelf")),
    loop("clip", 1000, () => ask("ines", "GET", `/api/clips/${watched}`)),
    loop("watch", 1000, () => ask("ines", "GET", `/api/clips/${watched}/watch`)),
    loop("viewings", 2000, () => ask("wil", "POST", `/api/clips/${watched}/viewings`)),
    loop("edge", 1000, async () => {
      const began = Date.now();
      const r = await fetch(playlist, { signal: AbortSignal.timeout(20_000) }).catch(() => null);
      await r?.arrayBuffer().catch(() => null);
      return { status: r?.status ?? 0, code: r ? "" : "no answer", ms: Date.now() - began, trace: null };
    }),
    loop("positions", 1000, () => ask("ines", "GET", "/api/positions")),
    loop("steps", 1000, () => ask("mara", "GET", `/api/clips/${C}/steps`)),
    loop("bench", 1000, () => ask("mara", "GET", "/api/bench/clips")),
    loop("uploads", 1000, () => ask("tomas", "GET", "/api/uploads")),
    loop("position", 1000, async () => {
      const mine = ++order, position = 10 + mine / 10;
      const a = await ask("ines", "PUT", `/api/clips/${watched}/position`, { viewing, order: mine, position });
      newest = position;
      if (a.json?.result === "saved") acknowledged = { order: mine, position };
      return a;
    }),
  ];
  say(`── ${label} ──`);
  const before = await clip("mara", C);
  ({ pause, stop, kill })[how](service);
  const gone = Date.now();
  await sleep(seconds * 1000);
  const during = JSON.stringify(Object.fromEntries(Object.entries(told).map(([k, t]) => [k, t.answers])));
  const healthThen = await ask(null, "GET", "/api/system/health");
  const steps = await ask("mara", "GET", `/api/clips/${C}/steps`);
  how === "pause" ? unpause(service) : start(service);
  const back = Date.now();
  say(`     health before it came back: ${healthThen.status} ${healthThen.text.slice(0, 200)}; steps: ${steps.status} ${steps.code ?? JSON.stringify(steps.json?.trouble)}`);
  const ready = await ended("mara", C, 300).catch((e) => ({ status: e.message }));
  say(`     the clip: ${before.status} -> ${ready.status} ${((Date.now() - back) / 1000).toFixed(1)} s after it was back, ${ready.processing?.pieces?.tries} tries for ${ready.processing?.pieces?.total}`);
  await Promise.race([other, sleep(180_000)]);
  const second = uploaded && (await ended("tomas", uploaded, 300).catch((e) => ({ status: e.message })));
  say(`     the upload: ${uploaded ? `finished, ${second.status}` : `NOT FINISHED ${trouble ?? "still at it"}`}`);
  await sleep(Math.max(0, back + 10_000 - Date.now()));                  // long enough to see that everything answers again
  going = false;
  await Promise.all(loops);
  for (const [what, t] of Object.entries(told)) if (!t.last) (failures++, say(`     WRONG ${what}: still not right at the end`));
  const recovered = Math.max(0, ...Object.values(told).map((t) => t.lastBad - back));
  say(`     the last answer that wasn't right: ${(recovered / 1000).toFixed(1)} s after it was back`);
  for (const [what, t] of Object.entries(told)) if (Object.keys(t.answers).length > 1 || t.slowest > 2000) say(`     ${what.padEnd(9)} ${JSON.stringify(t.answers)}, slowest ${t.slowest} ms`);
  await sleep(7000);
  const [[savedViewing, savedOrder, saved]] = sql(`SELECT viewing, ordering, position FROM positions WHERE person = 'ines' AND clip_id = '${watched}'`);
  const right = savedViewing === String(viewing) && Number(savedOrder) === acknowledged.order;
  say(`     position: the last that was said to be saved ${acknowledged.order}/${acknowledged.position}, in Postgres ${savedOrder}/${saved}${right ? "" : "  WRONG"}`);
  if (!right || ready.status !== "ready" || second?.status !== "ready") failures++;
  const all = await health();
  say(`     health: ${JSON.stringify(all)}`);
  void during; void newest; void gone;
}
say(failures ? `${failures} WRONG` : "nothing was lost, and nobody was told anything dishonest");
process.exit(failures ? 1 : 0);

/** As the page does it, on a slow line: a part a second, each tried again for two minutes. */
async function uploadSlowly(who, path, title) {
  const { print, size } = fingerprint(path);
  const { clipId } = (await until("it opens", 60, async () => { const a = await open(who, path, title); return a.status === 201 && a; })).json;
  for (let part = 1; part <= Math.ceil(size / (5 << 20)); part++) {
    await until(`part ${part}`, 120, async () => {
      const s = await sendPart(who, clipId, path, part, print).catch(() => null);
      if (s?.status !== 200) return false;
      await ask(who, "PUT", `/api/uploads/${clipId}/parts/${part}`, { etag: s.etag });
      return true;
    }, 1000);
    await sleep(1000);
  }
  await until("finish", 120, async () => (await ask(who, "POST", `/api/uploads/${clipId}/finish`)).status === 202, 1000);
  return clipId;
}
void randomUUID;
