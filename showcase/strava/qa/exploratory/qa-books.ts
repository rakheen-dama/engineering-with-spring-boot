// Independent QA: the books now, after everything. Every saved activity counted once and as it is, all 40 boards the sums, the outboxes empty.
//   node exploratory/qa-books.ts
import { Athlete } from "../support/api.ts";
import { boardsOf, fromActivities, fromEfforts, untold, wrongNow } from "../support/boards.ts";
import { SHARDS, sql } from "../support/stack.ts";
import { check, main } from "./lib.ts";

await main(async () => {
  const [saved, told] = [await fromActivities(), await fromEfforts()];
  const left = untold(saved, told);
  check(!left.length, `${saved.length} saved activities, each counted once and as it is`, left.slice(0, 5).join("; "));
  const wrong = await wrongNow(new Athlete("ada"), boardsOf(), fromActivities);
  check(!wrong.length, "all 40 boards are the sums", wrong.slice(0, 3).join("; "));
  const rows = await sql(SHARDS, "SELECT (SELECT count(*) FROM outbox), (SELECT count(*) FROM upload_chunks), (SELECT count(*) FROM activities)");
  console.log(`  per shard: outbox, unfinished upload chunks, activities: ${rows.map((r) => r.join("/")).join("  ")}`);
  check(rows.every((r) => r[0] === "0"), "every outbox is empty");
});
