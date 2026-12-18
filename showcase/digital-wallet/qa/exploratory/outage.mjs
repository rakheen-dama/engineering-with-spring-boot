// node exploratory/outage.mjs <container> [seconds down] [kill|pause]: a container is killed (or frozen: its connections
// stay open and nothing answers) under a steady load (RATE new people a second, 20 unless stated), and brought back. Does
// anybody die, is every refusal honest, does everything catch up without a person, and do the books agree?
import { audit, check, container, docker, finish, healthy, PROJECT, settled, sleep, watchMemory } from "./lib.mjs";
import { Load } from "./load.mjs";

const name = process.argv[2], seconds = Number(process.argv[3] ?? 35), how = process.argv[4] ?? "kill";
const rate = Number(process.env.RATE ?? 20);
const starts = async () => (await docker("inspect", "-f", "{{.Name}} {{.RestartCount}} {{.State.StartedAt}}", ...["gateway", "wallet-service", "funding-service", "notification-service", "outside-world", "postgres", "kafka", "jaeger"].filter((s) => s !== name).map(container))).trim();
const before = await starts();
const memory = watchMemory();
const load = await new Load(rate).start();
await sleep(15_000);                                           // steady: the first ones have been through all of it
await docker(how, container(name));
console.log(`t=${load.at()} s: ${name}: ${how}`);
await sleep(seconds * 1000);
await docker(how === "pause" ? "unpause" : "start", container(name));
console.log(`t=${load.at()} s: ${name} is back`);
const back = await healthy();
console.log(`t=${load.at()} s: every service UP again, ${back.took} s later`);
const dead = (await docker("ps", "-a", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--filter", "status=exited", "--format", "{{.Names}}: {{.Status}}")).trim();
check(!dead && (await starts()) === before, "nobody else died or was started again", dead || "none");
await sleep(15_000);                                           // the load goes on for a while
await load.finish();
const all = load.done.length, through = load.done.filter((d) => d.end === "cash-out paid").length;
check(all === through, "everybody got through all of it in the end", `${through} of ${all}`);
const bad = load.calls.filter((c) => /^(0|4\d\d|500)/.test(c.answer) && !c.answer.includes("handle-taken")).map((c) => `${c.what}: ${c.answer}`);
check(bad.length === 0, "every refusal was an honest 502, 503 or 504", bad.length ? [...new Set(bad)].join(", ") : "yes");
const caught = await settled();
check(caught.took !== null, "everything caught up by itself", `${caught.took} s after the load ended`);
await memory();
await audit(`after ${name} was down for ${seconds} s`);
finish();
