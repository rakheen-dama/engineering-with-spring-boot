// One store after the other is killed: what people are told, what goes on, and what is still there afterwards (contracts/README.md, "When something
// is down"). Not a journey.
//   node exploratory/away.ts [dynamodb,sqs,redis-1,redis-2,redis-3,rustfs,temporal]
import { randomUUID } from "node:crypto";
import { everyServiceIsReady, health, type Answer } from "../support/api.ts";
import { photo } from "../support/files.ts";
import { kill, REDIS, start } from "../support/infra.ts";
import { announce, draftNow, sendParts, wholeFeed, type Feed } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { copiesOf } from "../support/rows.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, main, same, since, type Scene } from "./lib.ts";

const STORES = ["dynamodb", "sqs", ...REDIS, "rustfs", "temporal"];
const chosen = process.argv[2]?.split(",") ?? STORES;
if (!chosen.every((c) => STORES.includes(c))) throw new Error(`one of ${STORES.join(", ")}`);
const file = await photo("away", { seed: 101 });

/** An answer that says what is wrong, in time. */
async function told(what: string, status: number, code: string, seconds: number, ask: () => Promise<Answer>) {
  const from = Date.now();
  const a = await ask().catch((e) => ({ status: 0, body: { code: e.message } }));
  check(a.status === status && a.body?.code === code && Date.now() - from <= seconds * 1000, `${what}: ${status} ${code} within ${seconds} s`, `${a.status} ${a.body?.code} after ${since(from)}`);
}
const fine = async (what: string, ask: () => Promise<Answer>) => {
  const a = await ask().catch((e) => ({ status: 0, body: { code: e.message } }));
  return check(a.status >= 200 && a.status < 300, `${what} goes on`, `${a.status} ${a.body?.code ?? ""}`);
};
/** Back, and a new photo of Ben's is in Ana's feed again. */
async function back(scene: Scene, store: string) {
  const at = Date.now();
  await start(store);
  await attempt(`${store} is back, and every service ready`, () => within(60, "ready", everyServiceIsReady, 500));
  // No service's health speaks of storage, the queues or Redis: posting itself says when they are back.
  const { draft } = await within(30, "a photo can be posted again", () => scene.sends("ben", file, `after ${store}`), 1000);
  await scene.reaches(draft, ["ana"], 120, `a photo after ${store}'s outage`);
  console.log(`      ${since(at)} after its start`);
}

await main({ ana: ["ben"] }, async (scene) => {
  const { ana, ben, cleo } = scene.people;
  const [first] = await scene.has("ben", file, ["before"]);
  await within(20, "Ana has it", async () => (await wholeFeed(ana)).some((p) => p.id === first));
  for (const store of chosen) {
    console.log(`── ${store}`);
    const before = (await wholeFeed(ana)).map((p) => p.id);
    const open = await announce(ben, file, scene.caption(`open while ${store} goes`));
    const openDraft = open.body.id as string;
    scene.remember(ben, openDraft);
    await kill(store);
    try {
      if (store === "dynamodb") {
        // 3 s in all for the store (contracts/README.md: "within 4 s").
        await Promise.all([
          told("the feed", 503, "database-unavailable", 4, () => ana.call("GET", "/api/feed")),
          told("what is new", 503, "database-unavailable", 4, () => ana.call("GET", "/api/feed/newest")),
          told("people", 503, "database-unavailable", 4, () => ana.call("GET", "/api/people")),
          told("following", 503, "database-unavailable", 4, () => cleo.call("PUT", "/api/people/dan/follow")),
          told("a profile", 503, "database-unavailable", 4, () => ana.call("GET", "/api/people/ben/posts")),
          told("drafts", 503, "database-unavailable", 4, () => ben.call("GET", "/api/drafts")),
          told("announcing", 503, "database-unavailable", 4, () => announce(ben, file, scene.caption("nowhere to write this"))),
        ]);
        await attempt("its readers aren't ready then, and the gateway says so", () => within(20, "DEGRADED", async () => {
          const { services } = await health();
          return ["post-service", "follow-service", "feed-api"].every((s) => services[s] === "DOWN") && services.gateway === "UP";
        }));
      }
      if (store === "sqs") {
        await fine("the feed", () => ana.call("GET", "/api/feed"));
        const { draft } = await scene.sends("ben", file, "while the queues are away");
        const id = await attempt("posting goes on", () => scene.posted("ben", draft, 60));
        if (id) {
          check((await copiesOf(id)).length === 0, "and waits for the queues");
          await start(store);
          await scene.reaches(draft, ["ana"], 60, "once they are back");
        }
      }
      if (REDIS.includes(store)) {
        // Which server holds what is the client's choice, so several posts are read several times.
        for (let i = 0; i < 6; i++) {
          const page: Answer = await ana.call("GET", "/api/feed");
          if (page.status !== 200 || !same((page.body as Feed).items.map((p) => p.id), before.slice(0, 20))) check(false, `look ${i + 1} at the feed without ${store}`, `${page.status} ${page.body?.code ?? "other posts"}`);
        }
        await fine("the feed", () => ana.call("GET", "/api/feed"));
        await fine("a post", () => ana.call("GET", `/api/posts/${first}`));
        const { draft } = await scene.sends("ben", file, `without ${store}`);
        await scene.reaches(draft, ["ana"], 60, `a photo without ${store}`);
      }
      if (store === "rustfs") {
        const key = randomUUID();
        await told("announcing", 503, "storage-unavailable", 8, () => announce(ben, file, scene.caption("announced twice"), key));
        await told("what storage has of an upload", 503, "storage-unavailable", 8, () => ben.call("GET", `/api/drafts/${openDraft}/upload`));
        await told("finishing", 503, "storage-unavailable", 8, () => ben.call("POST", `/api/drafts/${openDraft}/finish`));
        await fine("the feed", () => ana.call("GET", "/api/feed"));
        const jpeg = (await ana.json("GET", `/api/posts/${first}`)).pictures[0].jpegUrl as string;
        const unseen = await raw(jpeg);
        check([502, 504].includes(unseen.status), "a picture nobody has seen: 502 or 504 from the edge", unseen.status);
        await start(store);
        const again = await within(30, "the same key goes on", async () => {
          const a = await announce(ben, file, scene.caption("announced twice"), key);
          return a.status < 300 && a;
        });
        scene.remember(ben, again.body.id);
        await sendParts(ben, again.body.id, file, [1]);
        await ben.json("POST", `/api/drafts/${again.body.id}/finish`);
        await scene.reaches(again.body.id, ["ana"], 120, "the announcement that failed, said again with the same key");
        check((await draftNow(ben, openDraft)).status === "uploading", "and the upload from before is still open");
      }
      if (store === "temporal") {
        await fine("the feed", () => ana.call("GET", "/api/feed"));
        const { draft } = await scene.sends("ben", file, "while Temporal is away");
        await told("steps", 503, "temporal-unavailable", 5, () => ben.call("GET", `/api/drafts/${draft}/steps`));
        check((await draftNow(ben, draft)).status === "uploaded", "a file waits, uploaded");
        await attempt("processing-service isn't ready then", () => within(20, "DOWN", async () => (await health()).services["processing-service"] === "DOWN"));
        await named(Date.now() + 8000); // storage's event comes up to 5.5 s after the file, and has to find Temporal away
        check((await draftNow(ben, draft)).status === "uploaded", "and still waits after storage's event");
        await start(store);
        // An event that got lost costs 90 s at most (contracts/drafts.md).
        await scene.reaches(draft, ["ana"], 120, "once it is back");
      }
    } finally {
      await start(store);
    }
    await back(scene, store);
    const after = (await wholeFeed(ana)).map((p) => p.id);
    check(before.every((id) => after.includes(id)), "everything from before is still in Ana's feed", `${before.length} posts then, ${after.length} now`);
    check(after.every((id, i) => i === 0 || id < after[i - 1]), "each once, newest first");
    await ben.call("DELETE", `/api/drafts/${openDraft}`);
  }
}, chosen);
