// QA's own SQL on a real TimescaleDB, in the app's image and with the app's init.sh, but not in the app: a container of its own, with
// loan-counter's own migrations. Closing a shard is the one thing the fake can only pretend.
//   node checks/shards.ts [another migration …]        about half a minute; it stops its container at the end
// With checks/fake/V999__other-names.sql it must fail: that is how to see that it is about the real tables.
import { readFileSync } from "node:fs";
import { basename } from "node:path";
import { fileURLToPath } from "node:url";
import { migrations } from "./migrations.ts";

process.env.QA_PROJECT = `topk-qa-${Date.now().toString(36)}`;
const { closeShard, openShard, sql, titlesIn } = await import("../support/shards.ts");
const { container, docker } = await import("../support/infra.ts");
const { within } = await import("../support/wait.ts");
const { BOOKS, EVER } = await import("../exploratory/books.ts");

let wrong = 0;
const check = (ok: boolean, what: string, seen: unknown = "") => {
  if (!ok) wrong++;
  console.log(`${ok ? "ok   " : "WRONG"} ${what}${seen === "" ? "" : `: ${seen}`}`);
};
const image = /image: (timescale\/\S+)/.exec(readFileSync(new URL("../../compose.yaml", import.meta.url), "utf8"))![1];
const name = container("postgres");
const secret = "only-for-this-check";
await docker(["run", "-d", "--rm", "--name", name, "--memory", "512m", "--cpus", "1", "-e", `POSTGRES_PASSWORD=${secret}`, "-e", `COUNTER_DB_PASSWORD=${secret}`, "-e", `DESKS_DB_PASSWORD=${secret}`, "-e", "TIMESCALEDB_TELEMETRY=off",
  "-v", `${fileURLToPath(new URL("../../postgres/init.sh", import.meta.url))}:/docker-entrypoint-initdb.d/zz-init.sh:ro`, image], { seconds: 120 });
try {
  await within(60, "Postgres is there", async () => (await docker(["exec", name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres"])).includes("accepting"), 500);
  const files = [...migrations(fileURLToPath(new URL("../../loan-counter/src/main/resources/db/counter", import.meta.url))), ...process.argv.slice(2)];
  if (!files.length) throw new Error("setup: loan-counter has no migrations");
  // As loan-counter's user, who isn't a superuser; the loans last.
  for (const db of ["loans_0", "loans_2"]) for (const file of [...files, fileURLToPath(new URL("./shard.sql", import.meta.url))]) await sql(db, `SET ROLE counter;\n${readFileSync(file, "utf8")}`);
  console.log(`      ${files.map((f) => basename(f)).join(", ")}`);

  const books = async () => {
    const found: string[] = [];
    for (const [tag, , query] of BOOKS) if ((await sql("loans_0", `/* ${tag} */ ${query}`, { zone: "Europe/London" })).length) found.push(tag);
    return found.join();
  };
  check((await titlesIn(0, "qa-x-")).get("qa-x-a") === 4 && (await titlesIn(0, "qa-x-")).size === 1, "titles of a journey, with all their loans");
  check((await titlesIn(0, "qa_x")).size === 0, "a prefix is no pattern");
  await sql("loans_0", "INSERT INTO loans_by_minute (title_id, minute, loans) VALUES ('qa-x-b', '2026-07-01T13:00:00Z', 1)");
  check((await titlesIn(0, "qa-x-")).get("qa-x-b") === 0, "one that is only in the minutes is found, too");
  check((await books()) === "audit-hour", "and the audit misses it in the running sum", await books());
  await sql("loans_0", "DELETE FROM loans_by_minute WHERE title_id = 'qa-x-b'");
  check((await books()) === "", "the audit finds nothing wrong in books that agree", await books());
  check((await sql("loans_0", EVER)).map((r) => r.join("=")).sort().join() === "hw-0001=170,qa-x-a=0", "ever beyond the months: the opening figure");
  for (const [change, back, tag] of [
    ["UPDATE loans_by_month SET loans = 5 WHERE title_id = 'qa-x-a'", "UPDATE loans_by_month SET loans = 4 WHERE title_id = 'qa-x-a'", "audit-months,audit-total-months"],
    ["UPDATE loans_last_hour SET loans = 3", "UPDATE loans_last_hour SET loans = 2", "audit-hour"],
    ["UPDATE window_totals SET loans = loans + 1 WHERE kind = 'ever'", "UPDATE window_totals SET loans = loans - 1 WHERE kind = 'ever'", "audit-total-ever"],
    ["DELETE FROM window_totals WHERE kind = 'day'", "INSERT INTO window_totals (kind, start, loans, came_in_later) VALUES ('day', '2026-06-30T23:00:00Z', 9, 0)", "audit-total-days"],
    ["INSERT INTO set_aside (partition, first_offset, last_offset, loans, reason, loaned_from, loaned_to, set_aside_at) VALUES (0, 5, 5, 1, 'unreadable', '2026-06-24T13:07Z', '2026-07-01T13:08Z', '2026-07-01T13:07Z')", "DELETE FROM set_aside", "audit-aside"],
  ]) {
    await sql("loans_0", change);
    check((await books()) === tag, `the audit notices: ${change}`, await books());
    await sql("loans_0", back);
  }
  const [[id]] = await sql("loans_0", "/* gap */ INSERT INTO gaps (partition, reason, from_offset, to_offset, loaned_from, loaned_to, noticed_at) VALUES (0, 'records-expired', 0, 1, :'from'::timestamptz, :'to'::timestamptz, :'now'::timestamptz) RETURNING id", { from: "2026-07-01T12:00:00Z", to: "2026-07-01T13:00:00Z", now: "2026-07-01T13:07:00Z" });
  await sql("loans_0", "/* no-gap */ DELETE FROM gaps WHERE id = :'id'::bigint", { id });
  check((await sql("loans_0", "SELECT count(*) FROM gaps"))[0][0] === "0", "a gap can be put in and taken out");

  // Somebody like loan-counter: connected as its user, over TCP, and in the middle of something.
  const connect = (db: string, query: string) => docker(["exec", "-e", `PGPASSWORD=${secret}`, name, "psql", "-h", "127.0.0.1", "-U", "counter", "-d", db, "-X", "-A", "-t", "-c", query], { seconds: 60 }).then((out) => out.trim(), (e: Error) => e.message);
  const busy = connect("loans_2", "SELECT pg_sleep(50)");
  await within(10, "it is connected", async () => Number((await sql("postgres", "SELECT count(*) FROM pg_stat_activity WHERE datname = 'loans_2' AND usename = 'counter'"))[0][0]) > 0);
  const from = Date.now();
  await closeShard(2);
  console.log(`      closed within ${Date.now() - from} ms`);
  check(/terminating connection/.test(await busy), "closing a shard ends its sessions", (await busy).slice(-120));
  check(/not currently accepting connections/.test(await connect("loans_2", "SELECT 1")), "and nobody gets in any more");
  check((await connect("loans_0", "SELECT 1")) === "1", "the others are open");
  await openShard(2);
  const has = await connect("loans_2", "SELECT count(*) FROM shard_identity");
  check(has === "1", "opened again, its user gets in and it has what it had", has);
} finally {
  await docker(["stop", "-t", "5", name], { seconds: 30 }); // started with --rm: it is gone then
}
console.log(wrong ? `WRONG: ${wrong}` : "nothing wrong");
process.exit(wrong ? 1 : 0);
