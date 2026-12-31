// Two copies of each service of ours (not of the city, which is a stand-in): they share the work, the second ones are killed in the middle of a
// burst and come back, and nobody ever has two at once. Not a journey.
//   node exploratory/copies.ts [riders=60]
// Puts the second copies away again. The gateway finds both by their name in compose's DNS. Its own second copy publishes no port, so it is
// asked from inside the network.
import { spawn } from "node:child_process";
import { area, destinationOf } from "../support/geo.ts";
import { container, docker, REDIS } from "../support/infra.ts";
import { within } from "../support/wait.ts";
import { attempt, check, compose, copies, main } from "./lib.ts";

const riders = process.argv[2] ?? "60";
const services = [["ride-service", 31151], ["location-service", 31152], ["matching-service", 31153]] as const;
const burst = (...more: string[]) => new Promise<number | null>((ok) => spawn(process.execPath, [`${import.meta.dirname}/../load/burst.ts`, riders, "120", "20", ...more], { stdio: "inherit" }).once("exit", ok));
/** Asked from a container in the same network that has busybox's wget. */
const inside = (url: string, ...more: string[]) => docker(["exec", container(REDIS[0]), "wget", "-q", "-T", "5", "-O", "-", ...more, url]);
const actuator = (service: string, copy: number, port: number, path: string) => inside(`http://${container(service, copy)}:${port}/actuator/${path}`);
const isReady = (service: string, copy: number, port: number) => async () => (await actuator(service, copy, port, "health/readiness").catch(() => "")).includes('"UP"');
/** What a copy has counted: the sum of a metric's lines. */
const counted = async (service: string, copy: number, port: number, metric: string) =>
  (await actuator(service, copy, port, "prometheus")).split("\n").filter((l) => l.startsWith(metric)).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);

await main("J2", async ({ ada }) => {
  const second = container("gateway", 2);
  try {
    for (const [s] of services) copies(s, 2);
    for (const [s, port] of services) await attempt(`the second ${s} is ready`, () => within(120, "ready", isReady(s, 2, port), 1000));
    check((await burst()) === 0, "a burst on two copies of each: the books are right");
    for (const [s, port] of services.slice(0, 2)) {
      const each = [await counted(s, 1, port, "http_server_requests_seconds_count"), await counted(s, 2, port, "http_server_requests_seconds_count")];
      check(Math.min(...each) > 100, `both copies of ${s} have answered requests`, each.join(" and "));
    }
    const work = [await counted("matching-service", 1, 31153, "http_client_requests_seconds_count"), await counted("matching-service", 2, 31153, "http_client_requests_seconds_count")];
    check(Math.min(...work) > 20, "both copies of matching-service have searched", work.join(" and "));
    check((await burst(services.map(([s]) => `${s}:2`).join(","), "5")) === 0, "the second copies die in the middle and come back: the books are right");

    // A second gateway: the same fare through both is the same ride.
    compose("run", "-d", "--rm", "--no-deps", "-e", "MANAGEMENT_SERVER_ADDRESS=", "--name", second, "gateway"); // its own management address is the first one's name
    await attempt("the second gateway is ready", () => within(90, "ready", async () => (await inside(`http://${second}:31100/api/system/health`).catch(() => "")).includes('"UP"'), 1000));
    const fareId = await ada.fare(area("J2"), destinationOf(area("J2")));
    const through = JSON.parse(await inside(`http://${second}:31100/api/rides`, "--header", "X-Acting-As: ada", "--header", "Content-Type: application/json", "--post-data", JSON.stringify({ fareId })));
    const again = await ada.call("POST", "/api/rides", { fareId });
    check(again.status === 200 && again.body.rideId === through.rideId, "the same fare through both gateways is one ride", `${again.status}`);
  } finally {
    await docker(["stop", "-t", "30", second], { seconds: 60 }).catch(() => {}); // started with --rm: it is gone then
    for (const [s] of services) copies(s, 1);
  }
});
