// Unfollowing and following again within a second, and the same while feed-worker is down: what counts is how things stand in the end. Then the second look
// two minutes later (contracts/feeds.md) must change nothing. Not a journey. About 3 minutes.
//   node exploratory/again.ts [times=5]
import { photo } from "../support/files.ts";
import { kill, start } from "../support/infra.ts";
import { wholeFeed } from "../support/posting.ts";
import { storedFeed } from "../support/rows.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, main, same } from "./lib.ts";

const times = Number(process.argv[2] ?? 5);
const LOOK = Number(process.env.QA_SECOND_LOOK ?? 125) * 1000;
const file = await photo("again", { seed: 131, width: 900, height: 700 });

await main({ ana: ["ben", "dan"] }, async (scene) => {
  const { ana } = scene.people;
  const mine = (p: { caption: string }) => p.caption.startsWith(scene.caption("Dan"));
  const dans = (await scene.has("dan", file, Array.from({ length: 6 }, (_, i) => `Dan ${i + 1}`))).sort().reverse();
  await scene.has("ben", file, ["Ben"]);
  const has = async () => (await wholeFeed(ana)).filter(mine).map((p) => p.id);
  await within(20, "Ana has them all", async () => same(await has(), dans));
  const to = (method: "PUT" | "DELETE") => ana.json("PUT" === method ? "PUT" : "DELETE", "/api/people/dan/follow");
  const revision = async () => (await ana.json("GET", "/api/feed?limit=1")).revision as number;
  /** Until every message was heard: each adds one to the revision, if it found something to do, and then nothing moves for a while. */
  const settles = async () => {
    await named(Date.now() + 3000); // the queue's own delay is 2 s
    for (let last = -1, now = await revision(); last !== now; last = now, now = await revision()) await named(Date.now() + 3000);
  };
  const expects = async (what: string, ids: string[]) => {
    await attempt(what, () => within(15, "the feed is right", async () => same(await has(), ids)));
    check(same((await storedFeed("ana")).filter((e) => dans.includes(e.post)).map((e) => e.post), ids), `${what}: and so are the rows`);
  };

  for (let i = 1; i <= times; i++) {
    await to("DELETE");
    await to("PUT");
    await settles();
    await expects(`time ${i}: unfollowed and followed again at once, all of Dan's are there`, dans);
  }
  await to("DELETE");
  await to("PUT");
  await to("DELETE");
  await settles();
  await expects("unfollowed in the end: none is there", []);
  await to("PUT");
  await settles();
  await expects("followed: all are back", dans);

  await kill("feed-worker");
  for (const method of ["DELETE", "PUT", "DELETE"] as const) await to(method);
  await start("feed-worker");
  await attempt("feed-worker was down, unfollowed in the end: none is there", () => within(60, "none", async () => (await has()).length === 0));
  await kill("feed-worker");
  for (const method of ["PUT", "DELETE", "PUT"] as const) await to(method);
  await start("feed-worker");
  await attempt("feed-worker was down, followed in the end: all are back", () => within(60, "all", async () => same(await has(), dans)));

  const until = Date.now() + LOOK;
  let wrong = 0;
  while (Date.now() < until) {
    if (!same(await has(), dans)) wrong++;
    await named(Math.min(until, Date.now() + 1000));
  }
  check(wrong === 0, `for ${LOOK / 1000} s more, the second looks included, nothing changes`, `${wrong} looks were different`);
}, ["feed-worker"]);
