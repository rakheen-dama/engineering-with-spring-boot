import { execFile, execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { board, desksRest, everyServiceIsReady } from "../support/api.ts";
import { BoardWatch, type Seen } from "../support/board-watch.ts";
import { Desk, last202, lastAcceptedAt, Rush, type Receipt } from "../support/desk.ts";
import { podLog } from "../support/cluster.ts";
import { K3D, PROJECT } from "../support/env.ts";
import { cameBack, container, containers, start, unwell } from "../support/infra.ts";
import isThere from "../support/ready.ts";
import { differences, Truth } from "../support/truth.ts";
import { within } from "../support/wait.ts";

// What the scripts here and in load/ share. They run with node alone, on the running app, with nothing beside them, and end with 1 if something was
// wrong, or with 2 before they touch anything if the app isn't there or isn't whole.

export const APP = fileURLToPath(new URL("../..", import.meta.url));
const problems: string[] = [];

export function check(ok: boolean, what: string, seen: unknown = "") {
  console.log(`${ok ? "ok   " : "WRONG"} ${what}${seen === "" ? "" : `: ${seen}`}`);
  if (!ok) problems.push(what);
  return ok;
}
export const attempt = async <T>(what: string, fn: () => Promise<T>) => fn().then((v) => (check(true, what), v), (e) => void check(false, what, e.message));
export const seconds = (from: number, to = Date.now()) => `${((to - from) / 1000).toFixed(1)} s`;

export class Scene {
  readonly desk = new Desk("qa-1");
  readonly truth = new Truth();
  readonly watch = new BoardWatch();
  private readonly over = new AbortController();

  /** For scripts everything that isn't a refusal is sent again: 504 and no answer, too. */
  rush = (titles: string[], loansPerSecond: number, seconds: number) => new Rush(this.desk, { titles, loansPerSecond, seconds, signal: this.over.signal, lenient: true });
  get signal() {
    return this.over.signal;
  }
  /** Counted by then, and exact, with the first snapshots that have them. */
  exact = (what: string, receipts: Receipt[], within: number, from = last202(receipts)): Promise<Seen[] | undefined> =>
    attempt(`${what}: counted within ${within} s, and exact`, async () => {
      const boards = await this.watch.counted(lastAcceptedAt(receipts), from + within * 1000);
      const wrong = boards.flatMap((b) => differences(b, this.truth));
      if (wrong.length) throw new Error(wrong.slice(0, 5).join("; "));
      console.log(`      counted after ${seconds(from, Math.max(...boards.map((b) => b.got)))}`);
      return boards;
    });
  end() {
    this.over.abort();
    return this.watch.stop();
  }
}

/**
 * Runs a script's work; whatever happens, `putBack` is done, the services named are started again, and at the end everything is ready, the desks
 * rest, no board ever went back in time, and no other container ended by itself.
 */
export async function main(work: (scene: Scene) => Promise<void>, { services = [], putBack, remade = false }: { services?: string[]; putBack?: () => Promise<unknown>; remade?: boolean } = {}) {
  await isThere().then(() => within(60, "setup: the desks lend nothing, and everything is handed in", desksRest, 1000)).catch((e) => {
    console.error((e as Error).message);
    process.exit(2);
  });
  const scene = new Scene();
  const from = Date.now();
  const before = (await containers()).filter((c) => !services.some((s) => c.name === container(s)));
  try {
    await work(scene);
  } catch (e) {
    check(false, "the script came to its end", (e as Error).message);
  } finally {
    if (putBack) await putBack().catch((e) => check(false, "it can be put back", e.message));
    for (const s of services) await start(s).catch((e) => check(false, `${s} can be started again`, e.message));
    await attempt("every container and every service is there at the end", () => within(120, "ready", async () => !unwell(await containers()).length && (await everyServiceIsReady()), 1000));
    await attempt("the desks rest", () => within(90, "at rest", desksRest, 1000));
    await attempt("the board is live again", () => within(90, "live", async () => (await board("ever", 1)).state === "live", 500));
  }
  await scene.end();
  check(!scene.watch.problems.length, "no board ever went back in time or said what isn't so", scene.watch.problems.slice(0, 5).join("; "));
  if (!remade) {
    const back = cameBack(before, (await containers()).filter((c) => before.some((b) => b.name === c.name)));
    check(!back.length, "no other container ended by itself", back.join("; "));
  }
  logged(from);
  console.log(problems.length ? `WRONG: ${problems.length}` : "nothing wrong");
  process.exit(problems.length ? 1 : 0);
}

/** compose, for this project. */
export const compose = (...args: string[]) =>
  execFileSync("docker", ["compose", "-p", PROJECT, "-f", `${APP}/compose.yaml`, "--env-file", `${APP}/.env`, ...args], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
/** More or fewer copies of a service, without touching the others. */
export const copies = (service: string, n: number) => compose("up", "-d", "--no-deps", "--no-recreate", "--scale", `${service}=${n}`, service);
/** The app's run.sh; checks/ puts the fake's in its place. */
export const runSh = (...args: string[]) =>
  new Promise<void>((ok, no) => execFile(process.env.QA_RUN_SH ?? `${APP}/run.sh`, args, { timeout: 8 * 60_000 }, (e, _, err) => (e ? no(new Error(`run.sh ${args[0]}: ${err.slice(-500)}`)) : ok())));

/** Warnings and errors in the services' logs since a moment, the same ones counted together. To read, not a check. */
function logged(from: number, services = ["gateway", "loan-ingest", "loan-counter", "top-titles", "desks"]) {
  for (const service of services) {
    const out = K3D ? podLog(service, new Date(from)) : execFileSync("sh", ["-c", `docker logs --since ${new Date(from).toISOString()} ${container(service)} 2>&1`], { encoding: "utf8", maxBuffer: 1 << 27 });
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
