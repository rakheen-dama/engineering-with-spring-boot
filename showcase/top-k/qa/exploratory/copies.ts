// Two copies of each service (not of the desks, which are a stand-in): they share the work, the second ones are killed in the middle and stay away,
// and the figures are exact all the same. Not a journey.
//   node exploratory/copies.ts
// Puts the second copies away again. The gateway finds both by their name in compose's DNS. Its own second copy publishes no port, so it is asked
// from inside the network.
import { randomUUID } from "node:crypto";
import { passOf } from "../support/desk.ts";
import { container, docker, kill } from "../support/infra.ts";
import { titlesOf, titlesOnEveryShard } from "../support/loans.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, compose, copies, main } from "./lib.ts";

/** Asked from a container in the same network that has busybox's wget. */
const inside = (url: string, ...more: string[]) => docker(["exec", container("redis"), "wget", "-q", "-T", "5", "-O", "-", ...more, url]);
const actuator = (service: string, copy: number, port: number, path: string) => inside(`http://${container(service, copy)}:${port}/actuator/${path}`);
const isReady = (service: string, copy: number, port: number) => async () => (await actuator(service, copy, port, "health/readiness").catch(() => "")).includes('"UP"');
const answered = async (service: string, copy: number, port: number) =>
  (await actuator(service, copy, port, "prometheus")).split("\n").filter((l) => l.startsWith("http_server_requests_seconds_count")).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);
/** How many partitions each member of the group has. */
const shared = async () =>
  (await docker(["exec", container("kafka"), "/opt/kafka/bin/kafka-consumer-groups.sh", "--bootstrap-server", "127.0.0.1:9092", "--describe", "--group", "loan-counter", "--members"], { seconds: 60 }))
    .split("\n").filter((l) => l.startsWith("loan-counter ")).map((l) => Number(l.trim().split(/\s+/).at(-1)));

const alone = [["loan-ingest", 31151, "INGEST_INSTANCE=1"], ["gateway", 31150, "MANAGEMENT_SERVER_ADDRESS="]] as const;

await main(async ({ rush, desk, truth, exact }) => {
  for (const s of ["loan-counter", "top-titles"]) copies(s, 2);
  // An instance number of its own, and a management address that isn't the first one's name. Only loan-ingest gets the service's name: two gateways would take turns at it.
  for (const [s, , setting] of alone) compose("run", "-d", "--rm", "--no-deps", ...(s === "loan-ingest" ? ["--use-aliases"] : []), "-e", setting, "--name", container(s, 2), s);
  for (const [s, port] of [["loan-counter", 31152], ["top-titles", 31153], ...alone] as const) await attempt(`the second ${s} is ready`, () => within(120, "ready", isReady(s, 2, port), 1000));
  await attempt("the two loan-counters share the partitions, two each", () => within(60, "2 and 2", async () => (await shared()).join() === "2,2", 1000));

  const first = rush(titlesOnEveryShard("twoa", 8), 1000, 20);
  const receipts = await first.done;
  truth.add(first.loans);
  await exact("two of each", receipts, 60);
  for (const [s, port] of [["loan-ingest", 31151], ["top-titles", 31153]] as const) {
    const each = [await answered(s, 1, port), await answered(s, 2, port)];
    check(Math.min(...each) > 20, `both copies of ${s} have answered requests`, each.join(" and "));
  }

  // The same request through both gateways, and so through any loan-ingest, is one.
  const [title] = titlesOf("two", 1);
  const [key, lent] = [randomUUID() as string, Array.from({ length: 20 }, () => ({ titleId: title, at: Date.now() }))];
  const one = await desk.handIn(lent, { key });
  truth.add(lent);
  const body = JSON.stringify(desk.request(lent, key).body);
  await attempt("the second gateway takes the same request", () => inside(`http://${container("gateway", 2)}:31100/v1/loans`, "--header", `Authorization: Bearer ${passOf("qa-1")}`, "--header", `Idempotency-Key: ${key}`, "--header", "Content-Type: application/json", "--post-data", body));
  const after = await desk.handIn([{ titleId: title, at: lent[0].at }]);
  truth.add([{ titleId: title, at: lent[0].at }]);
  await exact("the same request through both gateways is one", [one, after], 60);

  const second = rush(titlesOnEveryShard("twob", 8), 1000, 40);
  await named(second.began + 8000);
  const died = Date.now();
  for (const s of ["loan-counter", "top-titles", "loan-ingest"]) await kill(s, 2);
  const last = await second.done;
  truth.add(second.loans);
  await exact("the second ones die in the middle, and nobody starts them", last, 60);
  console.log(`      ${((Date.now() - died) / 1000).toFixed(0)} s after they died; answers other than 202: ${JSON.stringify(second.failures())}`);
}, {
  putBack: async () => {
    for (const [s] of alone) await docker(["stop", "-t", "30", container(s, 2)], { seconds: 60 }).catch(() => {}); // started with --rm: it is gone then
    for (const s of ["loan-counter", "top-titles"]) copies(s, 1);
  },
});
