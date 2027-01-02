// Two copies of post-, follow- and feed-service, api and worker: they share the work, each copy is killed once while ten posts are on their way, and every
// post reaches every follower, once. Not a journey.
//   node exploratory/copies.ts [posts in a round=10]
// The second copies are started with `compose run`, not with --scale: post-service's management address is a name that two containers would share, and
// the second one couldn't listen there. They are removed at the end.
import { photo } from "../support/files.ts";
import { container, docker, kill, start } from "../support/infra.ts";
import { draftNow, wholeFeed } from "../support/posting.ts";
import { within } from "../support/wait.ts";
import { attempt, check, compose, main, same, type Scene } from "./lib.ts";

const count = Math.min(10, Number(process.argv[2] ?? 10)); // nobody may have more unfinished uploads
const SERVICES = [["post-service", 31151], ["follow-service", 31152], ["feed-api", 31153], ["feed-worker", 31153]] as const;
const file = await photo("copies", { seed: 121, width: 900, height: 700 });
/** Asked from a container in the same network that has busybox's wget. */
const isReady = (service: string, copy: number, port: number) => async () => (await docker(["exec", container("redis-1"), "wget", "-q", "-T", "5", "-O", "-", `http://${container(service, copy)}:${port}/actuator/health/readiness`]).catch(() => "")).includes('"UP"');

/** So many posts of Ben's at once; something happens while they are on their way. */
async function round(scene: Scene, name: string, meanwhile?: () => Promise<unknown>) {
  const sent = await Promise.all(Array.from({ length: count }, (_, i) => scene.sends("ben", file, `${name} ${i + 1}`)));
  if (meanwhile) {
    const open = (await Promise.all(sent.map(({ draft }) => draftNow(scene.people.ben, draft)))).filter((d) => d.status !== "posted").length;
    check(open > 0, `setup: ${name} while posts are on their way`, `${open} of ${count}`);
    await meanwhile();
  }
  // A killed relay's shard is taken over after 10 s, a killed worker's message comes back after 30 s.
  for (const { draft } of sent) await scene.reaches(draft, ["ana", "cleo"], 120, name);
}

await main({ ana: ["ben"], cleo: ["ben"] }, async (scene) => {
  const { ana, dan } = scene.people;
  try {
    for (const [service] of SERVICES) await compose("run", "-d", "--no-deps", "--use-aliases", "-e", "MANAGEMENT_SERVER_ADDRESS=", "--name", container(service, 2), service);
    for (const [service, port] of SERVICES) await attempt(`the second ${service} is ready`, () => within(120, "ready", isReady(service, 2, port), 1000));
    await round(scene, "with two of each");
    for (const copy of [2, 1]) {
      await round(scene, `copy ${copy} of each dies`, () => Promise.all(SERVICES.map(([service]) => kill(service, copy))));
      for (const [service] of SERVICES) await start(service, copy);
      for (const [service, port] of SERVICES) await attempt(`${service} ${copy} is back`, () => within(120, "ready", isReady(service, copy, port), 1000));
    }
    // Following while two relays read the same stream: once more on the revision for each of the two.
    await dan.json("GET", "/api/feed");
    await dan.json("PUT", "/api/people/ben/follow");
    await attempt("Dan follows Ben, and has his posts", () => within(20, "filled up", async () => (await wholeFeed(dan)).filter((p) => p.caption.startsWith(scene.caption(""))).length === 3 * count));
    const [hers, his] = [await wholeFeed(ana), await wholeFeed(dan)].map((feed) => feed.map((p) => p.id).filter((id) => feed.some((p) => p.id === id && p.caption.startsWith(scene.caption("")))));
    check(same(hers, his), "both have the same posts in the same order", `${hers.length} and ${his.length}`);
  } finally {
    for (const [service] of SERVICES) await docker(["rm", "-f", container(service, 2)], { seconds: 60 }).catch((e) => check(false, `the second ${service} is gone again`, e.message));
  }
}, SERVICES.map(([service]) => service));
