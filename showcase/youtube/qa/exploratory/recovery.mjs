// Every container killed once (SIGKILL) and started again: the seconds until what it does works again. Not a journey.
//
//   node exploratory/recovery.mjs [container …]        all ten, one after the other, about 3 minutes
//
// The app must be up, with one ready clip, and nothing else may be running. "Works" is asked from outside, every 100 ms: what
// people would notice first. Counted from `docker start`. Each is given 120 s; a kill is never left without its start.
import { execFileSync } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";

const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";
const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
const container = (name) => `showcase-youtube-${name}-1`;

const ask = async (path, { as = "ines", method = "GET", body } = {}) => {
  const r = await fetch(path.startsWith("http") ? path : `${BASE_URL}${path}`, {
    method, signal: AbortSignal.timeout(3000),
    headers: { "X-Acting-As": as, ...(body ? { "Content-Type": "application/json" } : {}) }, body: body && JSON.stringify(body),
  });
  const answer = { status: r.status, cache: r.headers.get("x-cache-status"), text: await r.text() };
  return { ...answer, json: () => JSON.parse(answer.text) };
};
const ok = async (...args) => (await ask(...args)).status === 200;
const everyServiceIsUp = async () => (await ask("/api/system/health")).json().status === "UP";

const shelf = (await ask("/api/shelf")).json();
const clip = shelf.benches.flatMap((b) => b.clips)[0];
if (!clip) throw new Error("there must be a ready clip");
const file = async (name) => (await ask(`/api/clips/${clip.id}/watch`)).json().playlistUrl.replace(/master\.m3u8$/, name);

// A name the edge hasn't got and storage hasn't either: 404 means that the edge has asked storage, 502 or 504 that it couldn't.
let made = 0;
const storageThroughTheEdge = async () => (await ask(await file(`not-there-${Date.now()}-${++made}`))).status === 404;
const savesPositions = async () => {
  const opened = await ask(`/api/clips/${clip.id}/viewings`, { method: "POST" });
  if (opened.status !== 201) return false;
  return (await ask(`/api/clips/${clip.id}/position`, { method: "PUT", body: { viewing: opened.json().viewing, order: 1, position: 4 } })).status === 200;
};
const uploadsOpen = async () => {
  const body = { title: "QA recovery", summary: "", sizeBytes: 1000, fingerprint: "0".repeat(64) };
  const opened = await ask("/api/uploads", { as: "tomas", method: "POST", body });
  if (opened.status !== 201) return false;
  await ask(`/api/uploads/${opened.json().clipId}`, { as: "tomas", method: "DELETE" });
  return true;
};
const temporalAnswers = async () => everyServiceIsUp();

const works = {
  gateway: { "the shelf": () => ok("/api/shelf"), "every service UP": everyServiceIsUp },
  "video-service": { "the shelf": () => ok("/api/shelf"), "every service UP": everyServiceIsUp },
  "processing-service": { "every service UP": everyServiceIsUp },
  postgres: { "the shelf": () => ok("/api/shelf"), "every service UP": everyServiceIsUp },
  redis: { "positions are saved": savesPositions },
  rustfs: { "a file that only storage has": storageThroughTheEdge, "an upload is opened": uploadsOpen },
  "storage-events": { "the relay answers": async () => docker("exec", container("rustfs"), "sh", "-c", "curl -s -m 2 -o /dev/null -w '%{http_code}' http://storage-events:8080/x || true") === "404" },
  edge: { "a piece": async () => ok(await file("master.m3u8")) },
  temporal: { "every service UP": temporalAnswers },
  jaeger: { "its page": () => ok("http://localhost:31130/") },
};

const wanted = process.argv.slice(2).length ? process.argv.slice(2) : Object.keys(works);
const results = [];
for (const name of wanted) {
  for (const [what, check] of Object.entries(works[name])) if (!(await check())) throw new Error(`before the kill already: ${what}`);
  docker("kill", container(name));
  const began = Date.now();
  let started;
  try {
    await sleep(3000); // long enough for the others to notice
  } finally {
    started = Date.now();
    docker("start", container(name));
  }
  const row = { container: name };
  await Promise.all(Object.entries(works[name]).map(async ([what, check]) => {
    while (!(await check().catch(() => false))) {
      if (Date.now() - started > 120_000) {
        row[what] = "not within 120 s";
        return;
      }
      await sleep(100);
    }
    row[what] = `${((Date.now() - started) / 1000).toFixed(1)} s`;
  }));
  results.push(row);
  console.log(JSON.stringify({ ...row, downFor: `${((started - began) / 1000).toFixed(1)} s` }));
  // The next one starts from a system that is whole again.
  const until = Date.now() + 120_000;
  while (!(await everyServiceIsUp().catch(() => false) && (await storageThroughTheEdge().catch(() => false)))) {
    if (Date.now() > until) throw new Error(`not whole again after ${name}`);
    await sleep(250);
  }
}
const failed = results.filter((r) => Object.values(r).some((v) => v.startsWith("not within")));
process.exit(failed.length ? 1 : 0);
