import { execFile } from "node:child_process";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";
import * as cluster from "./cluster";
import { EDGE_URL, INSIDE, K3D, PROJECT } from "./env";
import { by, within } from "./wait";

// What only the outside can see, with the commands of contracts/README.md, "Names QA relies on", and on k3d with
// kubectl (cluster.ts), as far as the journeys that run there need it.

export const container = (service: string) => `${PROJECT}-${service}-1`;

/** docker, without holding up the browsers. Never shows its arguments in an error: they may hold addresses. */
export function docker(args: string[], { input, seconds = 30 }: { input?: string; seconds?: number } = {}): Promise<string> {
  if (K3D) throw new Error(`this is for compose only: docker ${args[0]}`);
  return new Promise((resolve, reject) => {
    const child = execFile("docker", args, { encoding: "utf8", maxBuffer: 1 << 27, timeout: seconds * 1000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`docker ${args.slice(0, 2).join(" ")}: ${stderr.trim().slice(-500) || error.code}`)) : resolve(stdout));
    child.stdin!.on("error", () => {}); // it may end before it has read everything
    child.stdin!.end(input ?? "");
  });
}

/** A command inside a service's container. */
const inside = (service: string, command: string[], input?: string) =>
  K3D ? cluster.inside(service, command, input) : docker(["exec", "-i", container(service), ...command], { input });
const logs = (service: string) => (K3D ? cluster.logs(service) : docker(["logs", container(service)]));

const inStorage = (script: string, args: string[] = [], input?: string) => inside("rustfs", ["sh", "-c", script, "sh", ...args], input);

const uuid = (id: string) => {
  if (!/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(id)) throw new Error("not an id");
  return id;
};

// ── Containers ──
export const isRunning = async (service: string) => (await docker(["inspect", "-f", "{{.State.Running}}", container(service)])).trim() === "true";
/** Where somebody on this machine might look for storage: its usual ports, the one `run.sh infra` opens, and its addresses in the networks. */
export async function storageFromHere(): Promise<{ inside: string[]; tried: Record<string, string> }> {
  const addresses = K3D ? await cluster.addresses("rustfs")
    : (await docker(["inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}", container("rustfs")])).trim().split(/\s+/).filter(Boolean);
  // From inside, the same address answers: so it is storage's, and what is tried from here could have worked.
  // (On k3d the edge asks: storage's own pod may not call its Service.)
  const ask = 'curl -s -o /dev/null -w "%{http_code}" --max-time 5 "http://$1:9000/health/ready"';
  const answers = await Promise.all(addresses.map((a) => inside(K3D ? "edge" : "rustfs", ["sh", "-c", ask, "sh", a])));
  const tried: Record<string, string> = {};
  await Promise.all([...addresses.map((a) => `${a}:9000`), "localhost:9000", "localhost:31141", "rustfs:9000"].map(async (at) => {
    const answer = await fetch(`http://${at}/health/ready`, { signal: AbortSignal.timeout(3000) }).catch(() => null);
    tried[at] = answer ? `${answer.status} ${answer.headers.get("server") ?? ""}`.trim() : "no answer";
  }));
  return { inside: answers, tried };
}
/** Ports a container opens on this machine, like "8080/tcp -> 127.0.0.1:31140"; on k3d the ways into the cluster that lead to it. */
export const publishedPorts = async (service: string) =>
  K3D ? cluster.waysIn(service) : (await docker(["port", container(service)])).trim().split("\n").filter(Boolean);

// ── The edge ──
/** One file through the edge, all of it. The address is a permission, so an error doesn't show it. */
export async function take(address: string): Promise<{ status: number; bytes: number }> {
  const answer = await fetch(address, { signal: AbortSignal.timeout(20_000) }).catch((e) => {
    throw new Error(`the edge didn't answer: ${e.name}`);
  });
  return { status: answer.status, bytes: (await answer.arrayBuffer()).byteLength };
}

// ── Its log: one line per request, for watching and for the upload door ──
export interface EdgeLine {
  at: "watching" | "upload-door";
  method: string;
  status: number;
  clip: string;
  file?: string;
  part?: string;
  cache?: string;
  storage: string;
  bytes: number;
}

async function edgeLines(): Promise<EdgeLine[]> {
  return (await logs("edge")).split("\n").flatMap((line) => {
    if (!line.startsWith('{"time"')) return []; // nginx's own start-up lines
    try {
      return [JSON.parse(line)];
    } catch {
      throw new Error("the edge wrote a line that isn't JSON");
    }
  });
}

/** Puts a line into the edge's log that can be found again, so that "since then" depends on no clock. */
async function marked(): Promise<string> {
  const marker = randomUUID();
  const answer = await fetch(`${EDGE_URL}/v/${"A".repeat(22)}/9999999999/${marker}/marker`);
  if (answer.status !== 403) throw new Error(`the edge answered ${answer.status} to a made-up token`);
  return marker;
}

/** What the edge was asked from now on: `const since = await edgeLog(); …; await since.watching(clip)`. */
export async function edgeLog() {
  const from = await marked();
  const lines = async () => {
    const to = await marked();
    return within(10, "the edge's log has both marks", async () => {
      const all = await edgeLines();
      const [first, last] = [from, to].map((m) => all.findIndex((l) => l.clip === m));
      return first >= 0 && last > first && all.slice(first + 1, last);
    });
  };
  return {
    /** Files of the clip that were asked for, playlists too. */
    watching: async (clip: string) => (await lines()).filter((l) => l.at === "watching" && l.clip === clip && l.method === "GET"),
    /** The clip's parts that were sent, whatever the answer. */
    parts: async (clip: string) => (await lines()).filter((l) => l.at === "upload-door" && l.clip === clip && l.method === "PUT"),
  };
}
export type Since = Awaited<ReturnType<typeof edgeLog>>;

// ── Storage ──
export interface Stored {
  key: string;
  modified: string;
  etag: string;
  bytes: number;
}
const signed = `curl -sS --fail-with-body --max-time 10 --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY"`;
const tag = (xml: string, name: string) => new RegExp(`<${name}>([^<]*)</${name}>`).exec(xml)?.[1] ?? "";
const plain = (text: string) => text.replaceAll("&quot;", '"').replaceAll("&#34;", '"').replaceAll("&amp;", "&");

/** Everything below a prefix of the bucket, by key. */
export async function stored(prefix: string): Promise<Stored[]> {
  const xml = await inStorage(`${signed} "${INSIDE.storage}/clips?list-type=2&prefix=$1"`, [prefix]);
  if (!xml.includes("<ListBucketResult")) throw new Error(`storage didn't list ${prefix}`);
  if (tag(xml, "IsTruncated") === "true") throw new Error(`more than one page below ${prefix}`);
  return [...xml.matchAll(/<Contents>(.*?)<\/Contents>/gs)]
    .map(([, c]) => ({ key: plain(tag(c, "Key")), modified: tag(c, "LastModified"), etag: plain(tag(c, "ETag")), bytes: Number(tag(c, "Size")) }))
    .sort((a, b) => (a.key < b.key ? -1 : 1));
}
export const published = (clip: string) => stored(`media/${uuid(clip)}/`);
/** Pieces of the picture that storage has: more than none and fewer than all means "in the middle of transcoding". */
export const publishedPieces = async (clip: string) => (await published(clip)).filter((f) => /\/\d{3}p\/\d{5}\.m4s$/.test(f.key));

/** The parts storage has of an upload that isn't finished. The id of the upload is in each signed address. */
export async function storedParts(clip: string, partAddress: string): Promise<{ part: number; bytes: number }[]> {
  const uploadId = new URL(partAddress).searchParams.get("uploadId")!;
  const xml = await inStorage(`${signed} "${INSIDE.storage}/clips/uploads/$1?uploadId=$2"`, [uuid(clip), encodeURIComponent(uploadId)]);
  if (!xml.includes("<ListPartsResult")) throw new Error("storage didn't list the parts");
  return [...xml.matchAll(/<Part>(.*?)<\/Part>/gs)].map(([, p]) => ({ part: Number(tag(p, "PartNumber")), bytes: Number(tag(p, "Size")) }));
}

// ── Storage's events ──
const example = readFileSync(new URL("../../contracts/examples/storage-event.json", import.meta.url), "utf8");

interface RelayLine {
  method: string;
  status: number;
  processing: string;
}
const relayLines = async (): Promise<RelayLine[]> =>
  (await logs("storage-events")).split("\n").filter((l) => l.startsWith('{"time"')).map((l) => JSON.parse(l));

/**
 * Storage's event for a clip once more, from storage's container through the relay. `processing` is what processing-service
 * answered by the relay's own log: empty or 502 if it never got there.
 */
export async function sendEvent(clip: string): Promise<{ status: number; processing: string }> {
  const event = example.replaceAll("6f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f", uuid(clip));
  // Events have no mark in the relay's log, so two GETs, which nobody else sends there, stand around this one.
  const mark = `curl -s -o /dev/null ${INSIDE.relay}/storage-events-of-qa`;
  const gets = (await relayLines()).filter((l) => l.method === "GET").length;
  const status = await inStorage(`${mark}; curl -s -o /dev/null -w "%{http_code}" --max-time 15 -H "Content-Type: application/json" \
    -H "Authorization: Bearer $RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_PROCESSING" --data-binary @- ${INSIDE.relay}/storage-events; ${mark}`, [], event);
  const between = await within(10, "the relay's log has the event", async () => {
    const all = await relayLines();
    const at = all.flatMap((l, i) => (l.method === "GET" ? [i] : [])).slice(gets, gets + 2);
    return at.length === 2 && all.slice(at[0] + 1, at[1]).filter((l) => l.method === "POST");
  });
  const mine = between.filter((l) => String(l.status) === status);
  if (!mine.length) throw new Error(`the relay logged no event answered ${status}`);
  return { status: Number(status), processing: mine.at(-1)!.processing };
}

// ── Temporal ──
export interface Run {
  runId: string;
  type: string;
  status: string;
}
const temporal = (...args: string[]) => inside("temporal", ["temporal", ...args]);
export const workflowOf = (clip: string) => `process-${uuid(clip)}`;

/** Every run Temporal knows of a clip, the finished ones too, the newest first. */
export async function runs(clip: string): Promise<Run[]> {
  const listed = JSON.parse((await temporal("workflow", "list", "--query", `WorkflowId="${workflowOf(clip)}"`, "-o", "json")).trim() || "[]") ?? [];
  return listed.map((r: any) => ({ runId: r.execution.runId, type: r.type.name, status: r.status.replace("WORKFLOW_EXECUTION_STATUS_", "").toLowerCase() }));
}

/** One run is there, finished, and stays the only one; returns it. Temporal's list lags a little behind, so it is asked until it has one. */
export async function theOnlyRun(clip: string, deadline = Date.now() + 15_000): Promise<Run> {
  const found = await by(deadline, `Temporal lists a run of ${workflowOf(clip)}`, async () => {
    const all = await runs(clip);
    return all.length > 0 && all;
  });
  if (found.length !== 1) throw new Error(`${found.length} runs of ${workflowOf(clip)} in Temporal: ${found.map((r) => r.status).join(", ")}`);
  return found[0];
}

/**
 * Storage's events take about 5 s and Temporal's list lags, so a second run would show late. This looks at the list until
 * `seconds` after `since`, the last thing that could have started one: the run is there, and never another one.
 */
export async function staysTheOnlyRun(clip: string, since: number, seconds = 15): Promise<Run> {
  const run = await theOnlyRun(clip);
  while (Date.now() < since + seconds * 1000) {
    await sleep(Math.min(500, Math.max(1, since + seconds * 1000 - Date.now())));
    const now = await runs(clip);
    if (now.length !== 1 || now[0].runId !== run.runId) throw new Error(`${now.length} runs of ${workflowOf(clip)} ${((Date.now() - since) / 1000).toFixed(1)} s later: ${now.map((r) => r.status).join(", ")}`);
  }
  return theOnlyRun(clip);
}

/** What a finished run returned. */
export async function resultOf(clip: string, run: Run): Promise<{ outcome: string; reason?: string }> {
  if (run.status !== "completed") throw new Error(`the run is ${run.status}`);
  return JSON.parse(await temporal("workflow", "result", "--workflow-id", workflowOf(clip), "--run-id", run.runId, "-o", "json")).result;
}

/** Deletes a clip's finished run and waits until Temporal doesn't know it any more: 3 s to a minute. */
export async function forgetRun(clip: string) {
  await temporal("workflow", "delete", "--yes", "--workflow-id", workflowOf(clip));
  await within(120, "Temporal has forgotten the run", async () => {
    const gone = await temporal("workflow", "describe", "--workflow-id", workflowOf(clip)).then(() => false, (e) => /not found/i.test(e.message));
    return gone && (await runs(clip)).length === 0;
  }, 1000);
}

// ── The database ──
/** In psql, as its administrator. Rows of columns, as text. Values go in as :'name'. */
export async function sql(query: string, values: Record<string, string> = {}): Promise<string[][]> {
  const given = Object.entries(values).flatMap(([k, v]) => ["-v", `${k}=${v}`]);
  const out = await inside("postgres", ["psql", "-U", "postgres", "-d", "videos", "-X", "-q", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", ...given], query);
  return out.split("\n").filter(Boolean).map((line) => line.split("\t"));
}
/** A clip's status and version: every change adds one to the version. */
export async function row(clip: string): Promise<{ status: string; version: number } | null> {
  const [found] = await sql("SELECT status, version FROM clips WHERE id = :'id'::uuid", { id: uuid(clip) });
  return found ? { status: found[0], version: Number(found[1]) } : null;
}
export const reportedParts = async (clip: string) =>
  (await sql("SELECT part FROM upload_parts WHERE clip_id = :'id'::uuid ORDER BY part", { id: uuid(clip) })).map(([part]) => Number(part));
export const savedPosition = async (person: string, clip: string) => {
  const [found] = await sql("SELECT position FROM positions WHERE person = :'person' AND clip_id = :'id'::uuid", { person, id: uuid(clip) });
  return found ? Number(found[0]) : null;
};

// ── Who asked video-service without a token ──
/** Requests video-service answered 401, by its own count, since it started. */
export async function refusedCallers(): Promise<number> {
  const metrics = K3D ? await cluster.metrics("video-service") : await inside("redis", ["wget", "-qO-", "-T", "5", INSIDE.videoMetrics]);
  if (!metrics.includes("http_server_requests_seconds_count")) throw new Error("video-service has no request counts");
  return countOf401(metrics);
}
export const countOf401 = (metrics: string) =>
  metrics.split("\n").filter((l) => l.startsWith("http_server_requests_seconds_count{") && l.includes('status="401"')).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);
/** The same request as a playlist would make, by hand, on the network ffmpeg is on. */
export const askedByHand = async (address: string) =>
  K3D ? cluster.statusForFfmpeg(address) : Number(await inStorage(`curl -s -o /dev/null -w "%{http_code}" --max-time 5 "$1"`, [address]));
