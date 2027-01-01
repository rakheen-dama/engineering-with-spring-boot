// The shards' own books, after everything else: every table that counts the same loans says the same, no title is on two shards, nothing was set
// aside, and there is no gap. Not a journey. Nobody may be lending.
//   node exploratory/audit.ts
import { readFileSync } from "node:fs";
import { ZONE } from "../support/env.ts";
import { database, SHARDS, sql } from "../support/shards.ts";
import { BOOKS, EVER } from "./books.ts";
import { check, main } from "./lib.ts";

const opening = new Map(readFileSync(new URL("../../contracts/data/opening.csv", import.meta.url), "utf8").trim().split("\n").slice(1).map((l) => l.split(",") as [string, string]));

await main(async () => {
  const on = new Map<string, number[]>();
  for (const shard of SHARDS) {
    for (const [tag, what, query] of BOOKS) {
      const wrong = await sql(database(shard), `/* ${tag} */ ${query}`, { zone: ZONE });
      check(!wrong.length, `shard ${shard}: ${what}`, wrong.map((r) => r.join(" ")).join("; "));
    }
    // What a title was lent before Dueslip is in ever and nowhere else.
    const ever = await sql(database(shard), EVER);
    const odd = ever.filter(([id, more]) => more !== (opening.get(id) ?? "0"));
    check(!odd.length, `shard ${shard}: ever is the opening figure and all months`, odd.slice(0, 5).map((r) => r.join(" ")).join("; "));
    for (const [id] of ever) on.set(id, [...(on.get(id) ?? []), shard]);
  }
  const twice = [...on].filter(([, shards]) => shards.length > 1);
  check(!twice.length, `each of ${on.size} titles is on one shard`, twice.slice(0, 5).map(([id, shards]) => `${id} on ${shards.join(" and ")}`).join("; "));
});
