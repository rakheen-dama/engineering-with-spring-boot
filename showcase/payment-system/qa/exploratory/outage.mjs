// node exploratory/outage.mjs <container> [seconds down] [kill|pause]: a container is killed (or frozen: its connections
// stay open and nothing answers) under a small load, and brought back.
// What do merchants, customers and the dashboard see, and does everything catch up without a person?
import { K3D, audit, check, container, docker, finish, healthy, settled, sleep } from "./lib.mjs";
import { Load } from "./load.mjs";
import { People } from "./people.mjs";

const name = process.argv[2], seconds = Number(process.argv[3] ?? 35), how = process.argv[4] ?? "kill";
const people = new People();
await people.before(`${process.env.RD ?? "reports/exploratory"}/outage-${name}`);
const load = await new Load(Number(process.env.RATE ?? 5)).start();
await sleep(5000);
await docker(how, container(name));
console.log(`t=${load.at()} s: ${name}: ${how}`);
const down = Date.now();
await people.during();
await sleep(Math.max(0, seconds * 1000 - (Date.now() - down)));
await docker(how === "pause" ? "unpause" : "start", container(name));
console.log(`t=${load.at()} s: ${name} is back`);
const back = await healthy();
console.log(`t=${load.at()} s: every service UP again, ${back.took} s later`);
const dead = K3D ? "" : (await docker("ps", "-a", "--filter", "label=com.docker.compose.project=showcase-payment-system", "--filter", "status=exited", "--format", "{{.Names}}: {{.Status}}")).trim();
check(!dead, "no other container died of it", dead || "none");
if (dead) load.stopped = true;                                 // nobody new; those who wait go on trying
await sleep(10_000);
const { says, approvals } = await people.after();
check(says.customer.startsWith("Paid") && approvals === 1, "the customer who paid during it is told Paid, and charged once", says.customer);
await load.finish();
const caught = await settled(180);
check(caught.took !== null, "everything caught up by itself", `${caught.took} s after the load ended`);
audit(`after ${name} was down for ${seconds} s`);
finish();
