// The accounts, after everything else: no draft is stuck, every post is there once, every reader has every post of those they follow once and nobody else's,
// nothing is left in the queues, in Temporal or among the work files, and no container ran out of memory. Changes nothing. Not a journey.
//   node exploratory/accounts.ts
import { Person } from "../support/api.ts";
import { SQS_URL } from "../support/env.ts";
import { type Follows } from "../support/follows.ts";
import { docker, exec, SERVICES, container } from "../support/infra.ts";
import { wholeFeed } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { all, newestFirst, storedFeed, type PostRow } from "../support/rows.ts";
import { PEOPLE, type Who } from "../support/screen.ts";
import { files, published } from "../support/storage.ts";
import { within } from "../support/wait.ts";
import { attempt, check, main, same } from "./lib.ts";

const everybody = Object.keys(PEOPLE) as Who[];
const few = (ids: string[]) => (ids.length ? `${ids.length}: ${ids.slice(0, 5).join(", ")}` : "none");
/** As they are: a follow that is made anew fills a feed up, and would hide what was missing. */
const follows: Follows = {};
const popular = new Set<string>();
for (const who of everybody) {
  const { items } = await new Person(who).json<{ items: { id: Who; followedByMe: boolean; popular: boolean }[] }>("GET", "/api/people").catch((e) => {
    console.error(`setup: whom ${who} follows isn't known: ${(e as Error).message}`); // without it main() would take every follow away
    process.exit(2);
  });
  follows[who] = items.filter((i) => i.followedByMe).map((i) => i.id);
  for (const i of items) if (i.popular) popular.add(i.id);
}

const drafts = async () => (await all("postservice", "Scan", { TableName: "drafts", ConsistentRead: true })).map((r) => ({ id: r.draft_id.S!, status: r.draft_status.S!, post: r.post_id?.S, open: r.open_status?.S }));
const waiting = async (queue: string, which: string[]) => {
  const { status, body } = await raw(`${SQS_URL}/000000000000/${queue}?Action=GetQueueAttributes&AttributeName.1=All`);
  if (status !== 200) throw new Error(`${queue}: ${status}`);
  return which.reduce((sum, name) => {
    const found = new RegExp(`<Name>${name}</Name>\\s*<Value>(\\d+)</Value>`).exec(body.toString());
    if (!found) throw new Error(`${queue} has no ${name}`);
    return sum + Number(found[1]);
  }, 0);
};

await main(follows, async (scene) => {
  let stuck: string[] = [];
  await attempt("no draft is on its way any more", () => within(120, "none", async () => (stuck = (await drafts()).filter((d) => d.open).map((d) => `${d.id} ${d.status}`)).length === 0, 1000).catch(() => {
    throw new Error(few(stuck));
  }));

  const [closed, rows] = [await drafts(), await all("postservice", "Scan", { TableName: "posts", ConsistentRead: true })];
  const posts: PostRow[] = rows.map((r) => ({ id: r.post_id.S!, author: r.author_id.S!, caption: r.caption?.S ?? "", draft: r.draft_id.S! })).sort(newestFirst);
  const posted = new Map(closed.filter((d) => d.status === "posted").map((d) => [d.id, d.post]));
  check(posts.length > 0, "there are posts to look at", posts.length);
  check(posted.size === posts.length, "as many posts as posted drafts", `${posts.length} and ${posted.size}`);
  check(posts.every((p) => posted.get(p.draft) === p.id), "every post is the one its draft names", few(posts.filter((p) => posted.get(p.draft) !== p.id).map((p) => p.id)));
  const notPosted = closed.filter((d) => d.status !== "posted");
  const left: string[] = [];
  for (const d of notPosted) if ((await published(d.id)).length) left.push(`${d.id} ${d.status}`);
  check(!left.length, `nothing is published of the ${notPosted.length} drafts that were refused or discarded`, few(left));

  for (const reader of everybody) {
    const of = (authors: string[]) => posts.filter((p) => authors.includes(p.author)).map((p) => p.id);
    const copied = follows[reader]!.filter((a) => !popular.has(a));
    const [stored, feed] = [(await storedFeed(reader)).map((e) => e.post), (await wholeFeed(scene.people[reader])).map((p) => p.id)];
    // A feed is filled up with the newest 200 of the author who was followed, so below those rows may be missing, and the page is built: for each author by themselves.
    // (A feed that was first opened with over 200 posts in all to show has fewer, rightly: then this is a false alarm.)
    const missing = copied.flatMap((a) => of([a]).slice(0, 200)).filter((id) => !stored.includes(id));
    check(!missing.length, `${reader} follows ${follows[reader]!.join(", ") || "nobody"}: every post is stored`, `${stored.length} rows, missing ${few(missing)}`);
    check(stored.every((id) => of(copied).includes(id)), `${reader}: and no other's`, few(stored.filter((id) => !of(copied).includes(id))));
    check(same(feed, of(follows[reader]!)), `${reader}: the feed has each of them once, newest first`, `${feed.length} of ${of(follows[reader]!).length}`);
  }

  for (const queue of ["feed-fanout", "feed-fanout-chunks", "feed-follows"])
    await attempt(`${queue}: nobody waits`, () => within(40, "empty", async () => (await waiting(queue, ["ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible"])) === 0, 1000));
  check((await waiting("feed-dead-letters", ["ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible"])) === 0, "no dead letters");
  let runs: string[] = [];
  await attempt("no run goes on in Temporal", () => within(60, "none", async () => (runs = (JSON.parse((await exec("temporal", ["temporal", "workflow", "list", "--query", 'ExecutionStatus="Running"', "-o", "json"])) || "[]") as any[]).map((w) => w.execution.workflowId)).length === 0, 1000).catch((e) => {
    throw new Error(runs.length ? few(runs) : e.message);
  }));
  check((await files("work/")).length === 0, "no work files are left", few(await files("work/")));
  const killed = (await docker(["inspect", "-f", "{{.Name}} {{.State.OOMKilled}} {{.RestartCount}}", ...SERVICES.map((s) => container(s))])).split("\n").filter((l) => l && !l.endsWith(" false 0"));
  check(!killed.length, "no container ran out of memory or was brought back", killed.join("; "));
});
