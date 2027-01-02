// Every container that away.ts doesn't kill is killed once, with SIGKILL, while photos are on their way and while somebody says finish: what was finished becomes one
// post for every follower, and finish can be said again. Not a journey.
//   node exploratory/kills.ts [gateway,post-service,…]
import { everyServiceIsReady } from "../support/api.ts";
import { photo } from "../support/files.ts";
import { kill, start } from "../support/infra.ts";
import { announce, sendParts } from "../support/posting.ts";
import { copiesOf, postsOfDraft } from "../support/rows.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, main, same, since } from "./lib.ts";

const SERVICES = ["gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service", "storage-events", "edge", "jaeger"];
const chosen = process.argv[2]?.split(",") ?? SERVICES;
if (!chosen.every((c) => SERVICES.includes(c))) throw new Error(`one of ${SERVICES.join(", ")}`);
const file = await photo("kills", { seed: 181, width: 900, height: 700 });

await main({ ana: ["ben"], cleo: ["ben"] }, async (scene) => {
  const { ben } = scene.people;
  for (const service of chosen) {
    console.log(`── ${service}`);
    const sent = await Promise.all([1, 2, 3].map((i) => scene.sends("ben", file, `${service} ${i}`)));
    const open = await announce(ben, file, scene.caption(`${service}, finish`));
    const last = open.body.id as string;
    scene.remember(ben, last);
    await sendParts(ben, last, file, [1]);
    const finish = ben.call("POST", `/api/drafts/${last}/finish`).then((a) => a.status, () => 0);
    await kill(service);
    console.log(`      finish, said as it was killed: ${(await finish) || "no answer"}`);
    // Traces are for looking at: without Jaeger everything goes on.
    if (service === "jaeger") await scene.reaches(sent[0].draft, ["ana", "cleo"], 60, "without jaeger");
    const at = Date.now();
    await start(service);
    await attempt("every service is ready again", () => within(60, "ready", everyServiceIsReady, 500));
    const again = await within(30, "finish can be said again", async () => {
      const a = await ben.call("POST", `/api/drafts/${last}/finish`);
      return a.status === 202 && a;
    }, 500);
    check(again.body.id === last, "finish again: 202, the same draft");
    for (const draft of [...sent.map((s) => s.draft), last]) await scene.reaches(draft, ["ana", "cleo"], 120, service);
    console.log(`      all there ${since(at)} after its start`);
    check((await ben.call("POST", `/api/drafts/${last}/finish`)).status === 202, "finish once more, long after: 202");
  }
  // A message that was handled and not deleted comes back after 30 s (contracts/events.md): still one of each then?
  await named(Date.now() + 32_000);
  const wrong: string[] = [];
  for (const { id } of scene.drafts) {
    const posts = await postsOfDraft(id);
    if (posts.length !== 1 || !same((await copiesOf(posts[0].id)).map((c) => c.reader), ["ana", "cleo"])) wrong.push(`${id}: ${posts.length} posts`);
  }
  check(!wrong.length, `half a minute later each of the ${scene.drafts.length} is still one post, with a copy for each of the two`, wrong.join("; "));
}, chosen);
