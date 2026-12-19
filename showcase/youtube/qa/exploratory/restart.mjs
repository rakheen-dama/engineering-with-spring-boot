// `run.sh down` and `up` while one maker's clip is being transcoded, the other is in the middle of an upload, and Ines watches.
//
//   node exploratory/restart.mjs
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { readdirSync } from "node:fs";
import { ask, docker, ended, fingerprint, must, open, say, sendPart, sleep, sql, until, upload } from "./mischief-tools.mjs";

const folder = `${import.meta.dirname}/../files`;
const file = (n) => `${folder}/${readdirSync(folder).find((f) => f.startsWith(n))}`;
// Not the Sync one: while it waits, fetch must notice that its connections to the old gateway are gone.
const run = (...args) => promisify(execFile)(`${import.meta.dirname}/../../run.sh`, args, { maxBuffer: 1 << 24 });
let wrong = 0;
const check = (what, ok) => (ok || wrong++, say(`${ok ? "ok   " : "WRONG"} ${what}`));

const [[watched]] = sql("SELECT id FROM clips WHERE status = 'ready' AND length_seconds >= 60 ORDER BY ready_at LIMIT 1");
const forty = file("forty-megabytes-"), { print } = fingerprint(forty);
const half = (await open("tomas", forty, "QA restart: half of it sent")).json.clipId;
for (let part = 1; part <= 4; part++) {
  const s = await sendPart("tomas", half, forty, part, print);
  await must("tomas", "PUT", `/api/uploads/${half}/parts/${part}`, { etag: s.etag });
}
const clip = await upload("mara", file("sixty-"), "QA restart: sixty seconds");
await until("5 pieces are done", 90, async () => (await ask("mara", "GET", `/api/clips/${clip}/steps`)).json?.pieces?.done >= 5);
const { viewing } = await must("ines", "POST", `/api/clips/${watched}/viewings`);
for (let order = 1; order <= 3; order++) await must("ines", "PUT", `/api/clips/${watched}/position`, { viewing, order, position: 20 + order });
let at = Date.now();
await run("down");
say(`down took ${((Date.now() - at) / 1000).toFixed(1)} s, right after Ines's last report`);
at = Date.now();
await run("up", "--no-build");
say(`up: ready after ${((Date.now() - at) / 1000).toFixed(1)} s`);
const { items } = await must("ines", "GET", "/api/positions");
const position = items.find((i) => i.clip.id === watched)?.position;
say(`     Ines's last report was 23, half a second before down; now it is ${position}`);
const state = await must("tomas", "GET", `/api/uploads/${half}`);
check(`the upload still has its 4 parts (${state.stored})`, state.stored.length === 4);
for (let part = 5; part <= 8; part++) await sendPart("tomas", half, forty, part, print);
await must("tomas", "POST", `/api/uploads/${half}/finish`);
const c = await ended("mara", clip, 240);
check(`the clip is ${c.status} with ${c.processing.pieces.tries} tries for ${c.processing.pieces.total}, ${((Date.now() - at) / 1000).toFixed(1)} s after up began`, c.status === "ready");
check("the upload became a clip", (await ended("tomas", half, 240)).status === "ready");
const runs = JSON.parse(docker("exec", "showcase-youtube-temporal-1", "temporal", "workflow", "list", "--query", `WorkflowId="process-${clip}"`, "-o", "json"));
check(`${runs.length} run in Temporal`, runs.length === 1);
await sleep(0);
process.exit(wrong ? 1 : 0);
