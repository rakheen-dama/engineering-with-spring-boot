import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { Athlete, everyServiceIsReady, type Ride } from "../support/api.ts";
import { boardsOf, fromActivities, fromEfforts, untold, wrongNow } from "../support/boards.ts";
import { K3D, PROJECT } from "../support/env.ts";
import isThere from "../support/ready.ts";
import { cameBack, container, containers, start } from "../support/stack.ts";
import { within } from "../support/wait.ts";

// What the scripts here and in load/ share. They run with node alone, on the running app, with nothing beside them, and end with 1 if
// something was wrong.

export const APP = fileURLToPath(new URL("../..", import.meta.url));
const problems: string[] = [];

export function check(ok: boolean, what: string, seen: unknown = "") {
  console.log(`${ok ? "ok   " : "WRONG"} ${what}${seen === "" ? "" : `: ${seen}`}`);
  if (!ok) problems.push(what);
  return ok;
}
export const attempt = async (what: string, fn: () => Promise<unknown>) => fn().then(() => check(true, what), (e) => check(false, what, e.message));
export const since = (from: number) => `${((Date.now() - from) / 1000).toFixed(1)} s`;

/** Runs a script's work; whatever happens, everything named is started again and the script ends with the right code. `copies`: more containers that it kills itself. */
export async function main(work: () => Promise<void>, services: string[] = [], copies: string[] = []) {
  // As before the journeys: the right app, the right project, all of it there. Otherwise nothing is touched.
  await isThere().catch((e) => {
    console.error((e as Error).message);
    process.exit(2);
  });
  const before = (await containers()).filter((c) => ![...services.map((s) => container(s)), ...copies].includes(c.name));
  try {
    await work();
  } catch (e) {
    check(false, "the script came to its end", (e as Error).message);
  } finally {
    for (const s of services) await start(s).catch((e) => check(false, `${s} could be started again`, e.message));
    await attempt("every service is ready at the end", () => within(120, "ready", everyServiceIsReady, 1000));
  }
  const back = cameBack(before, await containers());
  check(!back.length, "no other container ended by itself", back.join("; "));
  console.log(problems.length ? `WRONG: ${problems.length}` : "nothing wrong");
  process.exit(problems.length ? 1 : 0);
}

/** The books: these rides are on the server point by point, each once, every saved activity is counted as it is, and all 40 boards say so. */
export async function audit(rides: { who: Athlete; ride: Ride }[], seconds = 60) {
  const wrong: string[] = [];
  const queue = [...rides];
  await Promise.all(Array.from({ length: 8 }, async () => {
    for (let one = queue.pop(); one; one = queue.pop()) {
      const { who, ride } = one;
      const route = await who.route(who.id, ride.id).catch((e) => e.message as string);
      if (JSON.stringify(route) !== JSON.stringify(ride.points)) wrong.push(`${who.id}/${ride.id}: ${typeof route === "string" ? route : `${route.length} points, or others, for ${ride.points.length}`}`);
    }
  }));
  check(!wrong.length, `${rides.length} rides are there with every point they had`, wrong.slice(0, 5).join("; "));
  let left: string[] = [];
  await within(seconds, "", async () => !(left = untold(await fromActivities(), await fromEfforts())).length, 500).catch(() => {});
  check(!left.length, "nothing saved is lost on the boards or counted twice", left.slice(0, 5).join("; "));
  const saved = await fromActivities();
  const gone = rides.filter(({ who, ride }) => ride.points.length > 1 && saved.filter((e) => e.athlete === who.id && e.activity === ride.id).length !== 1);
  check(!gone.length, "each of the rides is saved exactly once", gone.length || "");
  let boards: string[] = [];
  await within(15, "", async () => !(boards = await wrongNow(new Athlete("ada"), boardsOf(), fromActivities)).length, 500).catch(() => {});
  check(!boards.length, "all 40 boards are the sums of what was saved", boards.slice(0, 3).join("; "));
}

/** More or fewer copies of a service, without touching the others. */
export const copies = (service: string, n: number) =>
  execFileSync("docker", ["compose", "-p", PROJECT, "-f", `${APP}/compose.yaml`, "--env-file", `${APP}/.env`, "up", "-d", "--no-deps", "--no-recreate", "--scale", `${service}=${n}`, service], { stdio: ["ignore", "ignore", "pipe"] });

export const sh = (...args: string[]) => execFileSync(`${APP}/run.sh`, args, { stdio: ["ignore", "ignore", "inherit"] });

/** Error lines and worse in the services' logs since a moment, the same ones counted together. */
export async function logged(from: number, services = ["gateway", "activity-service", "live-service", "leaderboard-service", "companions"]) {
  if (K3D) return console.log("logs: support/capture.sh has them on k3d");
  for (const service of services) {
    const out = execFileSync("sh", ["-c", `docker logs --since ${new Date(from).toISOString()} ${container(service)} 2>&1`], { encoding: "utf8", maxBuffer: 1 << 27 });
    const lines = out.split("\n").filter((l) => /"level":\s*"(ERROR|WARN)"|\b(ERROR|WARN)\b/.test(l)).map((l) => {
      try {
        const { log, message } = JSON.parse(l);
        return `${log.level} ${String(message).split("\n")[0].replace(/[0-9a-f]{8}-[0-9a-f-]{27}/g, "<id>").replace(/\d{4,}/g, "<n>").slice(0, 160)}`;
      } catch {
        return l.slice(0, 160);
      }
    });
    console.log(`${service} logged ${lines.length} warnings and errors`);
    for (const [line, all] of Object.entries(Object.groupBy(lines, (l) => l))) console.log(`  ${String(all!.length).padStart(4)} x ${line}`);
  }
}
