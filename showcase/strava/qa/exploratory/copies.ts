// Two copies of activity-, live- and leaderboard-service: they share the work, the second ones are killed in the middle of it, and nothing is
// lost or counted twice. Not a journey.
//   node exploratory/copies.ts [phones=20] [seconds=40]
// Puts the second copies away again. The gateway finds both by their name in compose's DNS.
import { spawn } from "node:child_process";
import { container, docker } from "../support/stack.ts";
import { within } from "../support/wait.ts";
import { attempt, check, copies, main } from "./lib.ts";

const services = ["activity-service", "live-service", "leaderboard-service"];
const [phones, seconds] = [process.argv[2] ?? "20", process.argv[3] ?? "40"];
const crowd = (...more: string[]) => new Promise<number | null>((ok) => spawn(process.execPath, [`${import.meta.dirname}/../load/crowd.ts`, phones, seconds, ...more], { stdio: "inherit" }).once("exit", ok));
/** Requests a copy has answered, by its own count (the management port, asked from a container in the same network). */
const answered = async (service: string, copy: number, port: number) => {
  const metrics = await docker(["exec", container("rustfs"), "curl", "-sS", "--max-time", "5", `http://${container(service, copy)}:${port}/actuator/prometheus`]);
  return metrics.split("\n").filter((l) => l.startsWith("http_server_requests_seconds_count{")).reduce((sum, l) => sum + Number(l.split(" ").at(-1)), 0);
};

await main(async () => {
  try {
    for (const s of services) copies(s, 2);
    for (const s of services) await attempt(`the second ${s} has started`, () => within(90, "started", async () => /Started \w+Application/.test(await docker(["logs", container(s, 2)])), 1000));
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
