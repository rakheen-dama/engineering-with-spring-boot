import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { Dispatcher, everyServiceIsReady, Person } from "../support/api.ts";
import { neverTwo } from "../support/books.ts";
import { PROJECT } from "../support/env.ts";
import { area, type AreaName } from "../support/geo.ts";
import { cameBack, container, containers, databaseNow, offersSince, ridesSince, start } from "../support/infra.ts";
import isThere from "../support/ready.ts";
import { cityGoesHome, nobodyRides, partnersAnswer, Phone, RIDERS } from "../support/road.ts";
import { within } from "../support/wait.ts";

// What the scripts here and in load/ share. They run with node alone, on the running app, with nothing beside them, and end with 1 if
// something was wrong, or with 2 before they touch anything if the app isn't there or isn't whole.

export const APP = fileURLToPath(new URL("../..", import.meta.url));
const problems: string[] = [];

export function check(ok: boolean, what: string, seen: unknown = "") {
  console.log(`${ok ? "ok   " : "WRONG"} ${what}${seen === "" ? "" : `: ${seen}`}`);
  if (!ok) problems.push(what);
  return ok;
}
export const attempt = async <T>(what: string, fn: () => Promise<T>) => fn().then((v) => (check(true, what), v), (e) => void check(false, what, e.message));
export const since = (from: number) => `${((Date.now() - from) / 1000).toFixed(1)} s`;

export class Scene {
  readonly ada = new Person(RIDERS[0]);
  readonly ben = new Person(RIDERS[1]);
  readonly cas = new Person(RIDERS[2]);
  readonly gwen = new Dispatcher();
  /** The database's clock at the start. */
  began = 0;
  private readonly phones: Phone[] = [];

  /** On duty at this place; goes off duty at the end by itself. */
  async phone(id: string, place: { lat: number; lng: number }, says: Phone["says"]) {
    const phone = new Phone(id, place, says);
    this.phones.push(phone);
    return phone.onDuty();
  }
  home = () => Promise.all(this.phones.map((p) => p.offDuty()));
  offers = async (ride?: string) => (await offersSince(this.began)).filter((o) => !ride || o.ride === ride);
}

/** Runs a script's work; whatever happens, what is named (a service, or a copy of it as ride-service:2) is started again, the road is cleared, and the books must be right. */
export async function main(where: AreaName, work: (scene: Scene) => Promise<void>, services: string[] = []) {
  await isThere().catch((e) => {
    console.error((e as Error).message);
    process.exit(2);
  });
  const scene = new Scene();
  const from = Date.now();
  await partnersAnswer();
  await cityGoesHome();
  await nobodyRides();
  await within(45, "nobody is on duty in this area yet", async () => (await scene.gwen.free(area(where))).drivers.length === 0, 1000);
  scene.began = await databaseNow();
  const ours = services.map((s) => s.split(":")).map(([service, copy]) => ({ service, copy: Number(copy ?? 1) }));
  const before = (await containers()).filter((c) => !ours.some((o) => c.name === container(o.service, o.copy)));
  try {
    await work(scene);
  } catch (e) {
    check(false, "the script came to its end", (e as Error).message);
  } finally {
    for (const o of ours) await start(o.service, o.copy).catch((e) => check(false, `${o.service} can be started again`, e.message));
    await attempt("every service is ready at the end", () => within(120, "ready", everyServiceIsReady, 1000));
    await scene.home();
  }
  await attempt("the road is empty again", async () => {
    await partnersAnswer();
    await cityGoesHome();
    await nobodyRides();
  });
  await attempt("nobody ever had two at once", async () => {
    const two = neverTwo(await offersSince(scene.began), await ridesSince(scene.began));
    if (two.length) throw new Error(two.slice(0, 5).join("; "));
  });
  const back = cameBack(before, (await containers()).filter((c) => before.some((b) => b.name === c.name)));
  check(!back.length, "no other container ended by itself", back.join("; "));
  logged(from);
  console.log(problems.length ? `WRONG: ${problems.length}` : "nothing wrong");
  process.exit(problems.length ? 1 : 0);
}

/** compose, for this project. */
export const compose = (...args: string[]) =>
  execFileSync("docker", ["compose", "-p", PROJECT, "-f", `${APP}/compose.yaml`, "--env-file", `${APP}/.env`, ...args], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
/** More or fewer copies of a service, without touching the others. */
export const copies = (service: string, n: number) => compose("up", "-d", "--no-deps", "--no-recreate", "--scale", `${service}=${n}`, service);

/** Warnings and errors in the services' logs since a moment, the same ones counted together. To read, not a check. */
export function logged(from: number, services = ["gateway", "ride-service", "location-service", "matching-service", "city"]) {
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
    if (lines.length) console.log(`${service} logged ${lines.length} warnings and errors`);
    for (const [line, all] of Object.entries(Object.groupBy(lines, (l) => l))) console.log(`  ${String(all!.length).padStart(4)} x ${line}`);
  }
}
