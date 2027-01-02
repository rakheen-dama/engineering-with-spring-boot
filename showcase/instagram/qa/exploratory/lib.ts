import { execFile, execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";
import { everyServiceIsReady, Person } from "../support/api.ts";
import { PROJECT } from "../support/env.ts";
import type { TestFile } from "../support/files.ts";
import { setFollows, type Follows } from "../support/follows.ts";
import { cameBack, container, containers, docker, start } from "../support/infra.ts";
import { becomes, partials, post, postAll, takeBack } from "../support/posting.ts";
import isThere from "../support/ready.ts";
import { copiesOf, postsOfDraft } from "../support/rows.ts";
import type { Who } from "../support/screen.ts";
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
export const same = (a: unknown[], b: unknown[]) => JSON.stringify(a) === JSON.stringify(b);

export class Scene {
  readonly tag = Date.now().toString(36);
  readonly people = Object.fromEntries((["ana", "ben", "cleo", "dan", "the-gallery"] as Who[]).map((who) => [who, new Person(who)])) as Record<Who, Person>;
  readonly drafts: { by: Person; id: string }[] = [];
  /** Taken back at the end, if it is still unfinished then. */
  readonly remember = (by: Person, id: string) => void this.drafts.push({ by, id });
  caption = (what: string) => `QA ${this.tag} ${what}`;
  sends = (who: Who, file: TestFile, what: string) => post(this.people[who], file, this.caption(what), this.remember);
  has = (who: Who, file: TestFile, whats: string[]) => postAll(this.people[who], file, whats.map(this.caption), this.remember);
  posted = async (who: Who, draft: string, seconds: number) => (await becomes(this.people[who], draft, "posted", Date.now() + seconds * 1000)).postId!;
  /** One post of this draft, and these people have one copy each. */
  async reaches(draft: string, readers: string[], seconds: number, what: string) {
    await attempt(`${what}: one post, and a copy for ${readers.join(" and ")} each`, () => within(seconds, "so it is", async () => {
      const all = await postsOfDraft(draft);
      if (all.length > 1) throw new Error(`${all.length} posts`);
      return all.length === 1 && same((await copiesOf(all[0].id)).map((c) => c.reader), readers);
    }, 300));
  }
}

/** Runs a script's work; whatever happens, what is named (a service, or a copy of it as post-service:2) is started again. */
export async function main(follows: Follows, work: (scene: Scene) => Promise<void>, services: string[] = []) {
  await isThere().catch((e) => {
    console.error((e as Error).message);
    process.exit(2);
  });
  const scene = new Scene();
  const from = Date.now();
  const before = (await containers()).filter((c) => !services.some((s) => c.name === container(s)));
  try {
    await setFollows(scene.people, follows);
    await work(scene);
  } catch (e) {
    check(false, "the script came to its end", (e as Error).message);
  } finally {
    for (const s of services) await start(s).catch((e) => check(false, `${s} can be started again`, e.message));
    await attempt("every service is ready at the end", () => within(120, "ready", everyServiceIsReady, 1000));
    await attempt("uploads that broke off are taken back", () => takeBack(scene.drafts));
  }
  if (partials.gone) console.log(`      ${partials.gone} partial answers that were whole when asked again`);
  const back = cameBack(before, await containers());
  check(!back.length, "no other container ended by itself", back.join("; "));
  logged(from);
  console.log(problems.length ? `WRONG: ${problems.length}` : "nothing wrong");
  process.exit(problems.length ? 1 : 0);
}

/** compose, for this project. */
export const compose = (...args: string[]) =>
  docker(["compose", "-p", PROJECT, "-f", `${APP}/compose.yaml`, "--env-file", `${APP}/.env`, ...args], { seconds: 120 });
/** ../run.sh; checks/ puts a stand-in in its place. */
export const runSh = (...args: string[]) => promisify(execFile)(process.env.QA_RUN_SH ?? `${APP}/run.sh`, args, { timeout: 8 * 60_000 });

/** Warnings and errors in the services' logs since a moment, the same ones counted together. To read, not a check. */
function logged(from: number, services = ["gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service"]) {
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
