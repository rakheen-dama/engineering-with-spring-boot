// Storage and what stands around it, without any of our services: the upload door, the keys, the edge, the events, and
// Temporal's file. Takes about a minute. It kills and restarts storage and Temporal, so never beside anything else.
//   ./run.sh infra && (cd qa && node exploratory/storage.mjs)
import { execFileSync, spawnSync } from "node:child_process";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import { presign, s3 } from "./s3.mjs";

const PROJECT = "showcase-youtube";
const STORAGE = "http://localhost:31141", DOOR = "http://localhost:31123", EDGE = "http://localhost:31140";
const env = Object.fromEntries(readFileSync(new URL("../../.env", import.meta.url), "utf8").split("\n")
  .filter((l) => /^[A-Z_]+=/.test(l)).map((l) => [l.slice(0, l.indexOf("=")), l.slice(l.indexOf("=") + 1)]));
const video = { base: STORAGE, key: "video-service", secret: env.VIDEO_STORAGE_SECRET };
const processing = { base: STORAGE, key: "processing-service", secret: env.PROCESSING_STORAGE_SECRET };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
const container = (name) => `${PROJECT}-${name}-1`;
let failed = 0;
function check(ok, what, detail = "") {
  if (!ok) failed++;
  console.log(`${ok ? "ok  " : "FAIL"} ${what}${detail === "" ? "" : `: ${detail}`}`);
}
async function until(what, seconds, fn) {
  const started = Date.now();
  while (Date.now() - started < seconds * 1000) {
    if (await Promise.resolve().then(fn).catch(() => false)) return ((Date.now() - started) / 1000).toFixed(1);
    await sleep(200);
  }
  check(false, `within ${seconds} s: ${what}`);
  return null;
}
const status = async (url, options) => (await fetch(url, { ...options, signal: AbortSignal.timeout(15_000) })).status;

/** expectStatus(403, url, options?, what) */
async function expectStatus(expected, url, ...rest) {
  const got = await status(url, rest.length > 1 ? rest[0] : undefined);
  check(got === expected, rest.at(-1), got);
}

// ── Helpers: one upload, one watching address ──
async function open(clip) {
  const r = await s3(video, "POST", `/clips/uploads/${clip}`, { params: { uploads: "" } });
  return /<UploadId>(.*?)<\/UploadId>/.exec(r.text)?.[1];
}
const address = (clip, uploadId, part) =>
  presign({ ...video, base: DOOR, path: `/clips/uploads/${clip}`, params: { partNumber: String(part), uploadId } });
async function finish(clip, uploadId, etags) {
  const parts = etags.map((e, i) => `<Part><PartNumber>${i + 1}</PartNumber><ETag>${e}</ETag></Part>`).join("");
  const r = await s3(video, "POST", `/clips/uploads/${clip}`,
    { params: { uploadId }, body: `<CompleteMultipartUpload>${parts}</CompleteMultipartUpload>` });
  if (r.status !== 200) throw new Error(`finishing: ${r.status} ${r.text}`);
}
async function upload(clip = randomUUID()) {
  const id = await open(clip);
  const put = await fetch(address(clip, id, 1), { method: "PUT", body: randomBytes(1000) });
  await finish(clip, id, [put.headers.get("etag")]);
  return clip;
}
function watching(clip, file, { expires = Math.floor(Date.now() / 1000) + 3600, secret = env.EDGE_SECRET } = {}) {
  const token = createHash("md5").update(`${expires}/${clip} ${secret}`).digest("base64url");
  return `${EDGE}/v/${token}/${expires}/${clip}/${file}`;
}

async function theDoor() {
  console.log("\nThe upload door");
  const clip = randomUUID(), id = await open(clip);
  const origin = { Origin: "http://localhost:31100" };
  const five = randomBytes(5 * 1024 * 1024);
  const url = address(clip, id, 1);

  const preflight = await fetch(url, { method: "OPTIONS", headers: { ...origin, "Access-Control-Request-Method": "PUT" } });
  check(preflight.status === 204 && preflight.headers.get("access-control-allow-methods") === "PUT"
    && preflight.headers.get("access-control-allow-origin") === "*", "the browser's preflight is answered", preflight.status);
  const put = await fetch(url, { method: "PUT", headers: origin, body: five });
  const etag = put.headers.get("etag");
  check(put.status === 200 && etag === `"${createHash("md5").update(five).digest("hex")}"`, "a signed part of 5 MiB goes in", put.status);
  check(put.headers.get("access-control-expose-headers") === "ETag", "the page may read its ETag", etag);

  await expectStatus(403, url, "GET is refused");
  await expectStatus(403, url, { method: "DELETE" }, "DELETE is refused");
  const big = spawnSync("curl", ["-s", "-o", "/dev/null", "-w", "%{http_code}", "-T", "-", "-H", "Content-Length: 7000000", "-H", "Transfer-Encoding:",
    "-H", "Expect:", address(clip, id, 2)], { input: randomBytes(7_000_000), encoding: "utf8" }).stdout;
  const listed = await s3(video, "GET", `/clips/uploads/${clip}`, { params: { uploadId: id } });
  check(big === "413" && (listed.text.match(/<Part>/g) ?? []).length === 1, "7 MB is refused, and storage has no such part", big);
  const small = { method: "PUT", body: "x" };
  await expectStatus(403, url.split("?")[0], small, "unsigned is refused");
  await expectStatus(403, `${url.split("?")[0]}?partNumber=1&uploadId=${id}`, small, "a part without a signature is refused");
  await expectStatus(403, url.replace(/.$/, (c) => (c === "0" ? "1" : "0")), small, "an altered signature is refused");
  await expectStatus(403, url.replace("partNumber=1", "partNumber=3"), small, "the same signature for another part is refused");
  await expectStatus(403, presign({ ...video, base: DOOR, path: `/clips/uploads/${clip}` }), small, "signed, but not a part, is refused");
  await expectStatus(403, `${DOOR}/clips?list-type=2`, "nothing else is there");
  const expired = presign({ ...video, base: DOOR, path: `/clips/uploads/${clip}`, params: { partNumber: "1", uploadId: id }, seconds: 1 });
  await sleep(2500);
  await expectStatus(403, expired, small, "an expired address is refused");
}

async function theKeys() {
  console.log("\nA key per service, each for its own prefixes");
  const clip = randomUUID();
  const want = async (who, expected, method, path, options) => {
    const r = await s3(who, method, path, options);
    check(r.status === expected, `${who.key}: ${method} ${path.replace(clip, "…")}${options?.params ? ` ${options.params.prefix}` : ""} → ${expected}`, r.status);
  };
  await want(video, 200, "PUT", `/clips/uploads/${clip}`, { body: "x" });
  await want(video, 200, "HEAD", `/clips/uploads/${clip}`);
  await want(video, 403, "DELETE", `/clips/uploads/${clip}`);
  await want(video, 403, "PUT", `/clips/work/${clip}/1`, { body: "x" });
  await want(video, 403, "PUT", `/clips/media/${clip}/1`, { body: "x" });
  await want(processing, 200, "GET", `/clips/uploads/${clip}`);
  await want(processing, 403, "PUT", `/clips/uploads/${clip}`, { body: "x" });
  await want(processing, 403, "DELETE", `/clips/uploads/${clip}`);
  for (const prefix of ["work", "media"]) {
    await want(processing, 200, "PUT", `/clips/${prefix}/${clip}/1`, { body: "x" });
    await want(video, 403, "GET", `/clips/${prefix}/${clip}/1`);
    await want(processing, 200, "GET", "/clips", { params: { "list-type": "2", prefix: `${prefix}/${clip}/` } });
    await want(processing, 204, "DELETE", `/clips/${prefix}/${clip}/1`);
  }
  await want(processing, 403, "GET", "/clips", { params: { "list-type": "2", prefix: "uploads/" } });
  await want(processing, 403, "GET", "/rustfs/admin/v3/list-users");
}

async function watchingThroughTheEdge() {
  console.log("\nWatching");
  const clip = randomUUID(), file = "720p/00000.m4s";
  await s3(processing, "PUT", `/clips/media/${clip}/${file}`, { body: "a piece", extra: { "Cache-Control": "public, max-age=31536000, immutable" } });
  await expectStatus(403, `${STORAGE}/clips/media/${clip}/${file}`, "storage itself gives nobody a published file");
  const good = watching(clip, file);
  const first = await fetch(good);
  check(first.status === 200 && await first.text() === "a piece", "a good token opens it", `${first.status} ${first.headers.get("x-cache-status")}`);
  check(first.headers.get("access-control-expose-headers") === "X-Cache-Status", "the page may read where it came from");
  check((await fetch(good)).headers.get("x-cache-status") === "HIT", "the second time it comes from the edge", "HIT");
  const token = good.split("/")[4];
  await expectStatus(403, good.replace(token, (token[0] === "A" ? "B" : "A") + token.slice(1)), "an altered token");
  await expectStatus(404, good.replace(`/v/${token}/`, "/v/").replace(/\/v\/\d+/, "/v"), "no token");
  await expectStatus(410, watching(clip, file, { expires: Math.floor(Date.now() / 1000) - 1 }), "an expired token");
  await expectStatus(403, watching(randomUUID(), file).replace(/[0-9a-f-]{36}/, clip), "another clip's token");
  await expectStatus(404, watching(clip, "720p/00009.m4s"), "a file that isn't there");
  await expectStatus(403, `${DOOR}/clips/media/${clip}/${file}`, "the upload door doesn't give it either");
  return clip;
}

// ── Events: this process stands in for processing-service ──
const received = [];
let answer = 204;
const receiver = createServer((request, response) => {
  let body = "";
  request.on("data", (d) => (body += d)).on("end", () => {
    received.push({ at: Date.now(), answered: answer, authorization: request.headers.authorization, method: request.method, body });
    response.writeHead(answer).end();
  });
});
const about = (clip, code) => received.filter((e) => e.body.includes(clip) && (!code || e.answered === code));

async function events() {
  console.log("\nEvents");
  await new Promise((r) => receiver.listen(31102, "127.0.0.1", r));
  answer = 204;
  const first = await upload();
  let took = await until("the event", 20, () => about(first, 204).length);
  check(took, "an event is delivered", `after ${took} s`);
  const event = about(first)[0];
  check(event.authorization === `Bearer ${env.STORAGE_EVENTS_TOKEN}`, "with storage's token", "Authorization: Bearer …");
  if (process.env.SHOW_EVENT) console.log(JSON.stringify(JSON.parse(event.body), null, 2));

  answer = 503;
  const second = await upload();
  await until("refused at least once", 20, () => about(second, 503).length);
  answer = 204;
  took = await until("delivered again after a 503", 60, () => about(second, 204).length);
  const at = about(second).map((e) => e.at);
  check(took, "delivered again after a 503", `${at.length} tries, ${at.slice(1).map((t, i) => ((t - at[i]) / 1000).toFixed(1)).join(" s, ")} s apart`);

  answer = 503;
  const third = await upload();
  await until("refused at least once", 20, () => about(third, 503).length);
  docker("kill", container("rustfs"));
  answer = 204;
  await sleep(1000);
  check(!about(third, 204).length, "storage is killed with the event undelivered");
  const started = Date.now();
  docker("start", container("rustfs"));
  await until("storage answers", 60, async () => await status(`${STORAGE}/health/ready`) === 200);
  const ready = ((Date.now() - started) / 1000).toFixed(1);
  took = await until("delivered after storage came back", 60, () => about(third, 204).length);
  check(took, "storage started again: the event is delivered", `ready after ${ready} s, the event ${took} s later`);
  const fourth = await upload();
  took = await until("a new event after the restart", 30, () => about(fourth, 204).length);
  check(took, "and so are new ones", `after ${took} s`);

  for (const code of [400, 401]) {
    answer = code;
    const clip = await upload();
    await until(`answered ${code}`, 20, () => about(clip, code).length);
    answer = 204;
    await sleep(8000);
    console.log(`note an event answered ${code}: ${about(clip, 204).length ? "sent again" : "not sent again within 8 s"}`);
  }
  receiver.close();
  receiver.closeAllConnections();
}

async function anotherAddress(clip) {
  console.log("\nStorage comes back with another address");
  const ip = () => docker("inspect", "-f", `{{(index .NetworkSettings.Networks "${PROJECT}_media").IPAddress}}`, container("rustfs"));
  const cached = watching(clip, "720p/00000.m4s");
  const before = ip();
  docker("stop", container("rustfs"));
  const away = await fetch(cached);
  check(away.status === 200 && away.headers.get("x-cache-status") === "HIT", "while it is away, what the edge has is served", `${away.status} ${away.headers.get("x-cache-status")}`);
  const started = Date.now(), missing = await fetch(watching(clip, "720p/00001.m4s"));
  check([502, 504].includes(missing.status) && missing.headers.get("access-control-allow-origin") === "*",
    "and what it lacks is an error the page can read", `${missing.status} after ${((Date.now() - started) / 1000).toFixed(1)} s`);
  // Somebody else takes its address meanwhile.
  docker("run", "-d", "--rm", "--name", `${PROJECT}-squatter`, "--network", `${PROJECT}_media`, "--memory", "16m", "--cpus", "0.1", "nginx:1.30.9-alpine", "sleep", "120");
  try {
    docker("start", container("rustfs"));
    await until("storage answers", 60, async () => await status(`${STORAGE}/health/ready`) === 200);
    const put = await s3(processing, "PUT", `/clips/media/${clip}/720p/00002.m4s`, { body: "new" });
    const took = await until("the edge finds it", 60, async () => await status(watching(clip, "720p/00002.m4s")) === 200);
    check(put.status === 200 && took && ip() !== before, "the edge finds it", `${before} → ${ip()}, ${took} s after storage was ready`);
    const door = await until("the door finds it", 60, async () => {
      const id = randomUUID();
      return (await fetch(address(id, await open(id), 1), { method: "PUT", body: "x" })).status === 200;
    });
    check(door, "and so does the upload door", `${door} s`);
  } finally {
    docker("stop", "-t", "1", `${PROJECT}-squatter`);
  }
}

async function temporalsFile() {
  console.log("\nTemporal");
  const temporal = (...args) => spawnSync("docker", ["exec", container("temporal"), "temporal", ...args], { encoding: "utf8" });
  const start = (id) => temporal("workflow", "start", "--type", "Nothing", "--task-queue", "nobody", "--workflow-id", id);
  const isRunning = (id) => temporal("workflow", "describe", "--workflow-id", id, "-o", "json").stdout.includes("WORKFLOW_EXECUTION_STATUS_RUNNING");
  const end = async (id, seconds) => {
    temporal("workflow", "terminate", "--workflow-id", id);
    temporal("workflow", "delete", "--yes", "--workflow-id", id);
    return until("the run is gone", seconds, () => temporal("workflow", "describe", "--workflow-id", id).stderr.includes("workflow not found"));
  };
  const first = `check-${randomUUID()}`, second = `check-${randomUUID()}`;
  start(first);
  let took = await end(first, 60);
  check(took, "a finished run can be deleted", `gone after ${took} s`);

  start(second);
  docker("stop", container("temporal"));
  docker("start", container("temporal"));
  took = await until("Temporal answers", 60, () => temporal("operator", "cluster", "health").stdout.trim() === "SERVING");
  check(isRunning(second), "a run survives a stop and a start", `answering after ${took} s`);
  took = await end(second, 120);
  console.log(`note deleted right after the restart: gone after ${took} s`);
}

const sections = {
  door: theDoor, keys: theKeys, watching: watchingThroughTheEdge, events,
  address: async () => anotherAddress(await watchingThroughTheEdge()), temporal: temporalsFile,
};
// All of them, or those named: node exploratory/storage.mjs events temporal
const wanted = process.argv.slice(2);
for (const name of wanted.length ? wanted : Object.keys(sections).filter((n) => n !== "watching")) await sections[name]();
console.log(failed ? `\n${failed} check(s) failed` : "\nall checks passed");
process.exit(failed ? 1 : 0);
