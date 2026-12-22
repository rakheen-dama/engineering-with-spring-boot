// Two copies of activity-, live- and leaderboard-service: they share the work, the second ones are killed in the middle of it, and nothing is
// lost or counted twice. Not a journey.
//   node exploratory/copies.ts [phones=20] [seconds=40]
// Puts the second copies away again. The gateway finds both by their name in compose's DNS.
import { spawn } from "node:child_process";
import { container, docker } from "../support/stack.ts";
import { within } from "../support/wait.ts";
import { attempt, check, copies, main } from "./lib.ts";

const services = ["activity-service", "live-service", "leaderboard-service"];
const ports = [["activity-service", 31151], ["live-service", 31152], ["leaderboard-service", 31153]] as const;
const [phones, seconds] = [process.argv[2] ?? "20", process.argv[3] ?? "40"];
const crowd = (...more: string[]) => new Promise<number | null>((ok) => spawn(process.execPath, [`${import.meta.dirname}/../load/crowd.ts`, phones, seconds, ...more], { stdio: "inherit" }).once("exit", ok));
/** What a copy's management port says (asked from a container in the same network). */
const actuator = (service: string, copy: number, port: number, path: string) =>
  docker(["exec", container("rustfs"), "curl", "-sS", "--max-time", "5", `http://${container(service, copy)}:${port}/actuator/${path}`]);
const readiness = (service: string, copy: number, port: number) => actuator(service, copy, port, "health/readiness");
/** Requests a copy has answered, by its own count. */
const answered = async (service: string, copy: number, port: number) => {
  const metrics = await actuator(service, copy, port, "prometheus");
  return metrics.split("\n").filter((l) => l.startsWith("http_server_requests_seconds_count{")).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);
};

await main(async () => {
  try {
    for (const s of services) copies(s, 2);
    // Ready, not only started: the gateway's health probe may ask either copy, and the crowd begins only on a ready system.
    for (const [s, port] of ports) await attempt(`the second ${s} is ready`, () => within(90, "ready", async () => (await readiness(s, 2, port).catch(() => "")).includes('"UP"'), 1000));
    check((await crowd()) === 0, "a crowd on two copies of each: the books are right");
    for (const [service, port] of [["activity-service", 31151], ["live-service", 31152]] as const) {
      const each = [await answered(service, 1, port), await answered(service, 2, port)];
      check(Math.min(...each) > 100, `both copies of ${service} have answered requests`, each.join(" and "));
    }
    check((await crowd(services.map((s) => `${s}:2`).join(","), "15")) === 0, "the second copies die in the middle and come back: the books are right");
  } finally {
    for (const s of services) copies(s, 1);
  }
});
