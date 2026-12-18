// `run.sh down` and `run.sh up` in the middle of a clip: it goes on from where it was. Not a journey.
//
//   node exploratory/down-up.mjs
//
// The app must be up, and nothing else may be running.
import { execFileSync } from "node:child_process";
import { api, docker, steps, until, uploadSixty } from "../load/app.mjs";

const run = (...args) => execFileSync(`${import.meta.dirname}/../../run.sh`, args, { stdio: ["ignore", "ignore", "inherit"] });
const seconds = (from) => `${((Date.now() - from) / 1000).toFixed(1)} s`;

const clip = await uploadSixty();
const before = await until("5 pieces are done", 90, async () => ((s) => s.pieces?.done >= 5 && s.pieces)(await steps(clip)));
console.log(`down with ${before.done} of ${before.total} pieces done`);
let began = Date.now();
run("down");
console.log(`down took ${seconds(began)}`);
began = Date.now();
run("up", "--no-build");
console.log(`up, every service ready, after ${seconds(began)}`);
const ended = await until("the clip is ready", 240, async () => ((c) => ["ready", "refused"].includes(c.status) && c)(await api("GET", `/api/clips/${clip}`)));
const { tries, total } = ended.processing.pieces;
console.log(`the clip is ${ended.status} ${seconds(began)} after up began, with ${tries} tries for ${total} pieces`);
const runs = JSON.parse(docker("exec", "showcase-youtube-temporal-1", "temporal", "workflow", "list", "--query", `WorkflowId="process-${clip}"`, "-o", "json"));
console.log(`${runs.length} run in Temporal`);
// Three were running, and each may have been told to stop and begun once more before the container was gone.
process.exit(ended.status === "ready" && tries <= total + 6 && runs.length === 1 ? 0 : 1);
