// QA's own SQL on a real TimescaleDB, in the app's image and with the app's init.sh, but not in the app: a container of its own, with the tables as
// contracts/counting.md describes them. Closing a shard is the one thing the fake can only pretend.
//   node checks/shards.ts        about half a minute; it stops its container at the end
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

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
  for (const db of ["loans_0", "loans_2"]) await sql(db, readFileSync(new URL("./schema.sql", import.meta.url), "utf8").trim().replace(/;$/, ""));

  const books = async () => {
    const found: string[] = [];
    for (const [tag, , query] of BOOKS) if ((await sql("loans_0", `/* ${tag} */ ${query}`, { zone: "Europe/London" })).length) found.push(tag);
    return found.join();
  };
  check((await titlesIn(0, "qa-x-")).get("qa-x-a") === 4 && (await titlesIn(0, "qa-x-")).size === 1, "titles of a journey, with all their loans");
  check((await titlesIn(0, "qa_x")).size === 0, "a prefix is no pattern");
  await sql("loans_0", "INSERT INTO loans_by_minute VALUES ('qa-x-b', '2026-07-01T13:00:00Z', 1)");
  check((await titlesIn(0, "qa-x-")).get("qa-x-b") === 0, "one that is only in the minutes is found, too");
  check((await books()) === "audit-hour", "and the audit misses it in the running sum", await books());
  await sql("loans_0", "DELETE FROM loans_by_minute WHERE title_id = 'qa-x-b'");
  check((await books()) === "", "the audit finds nothing wrong in books that agree", await books());
  check((await sql("loans_0", EVER)).map((r) => r.join("=")).sort().join() === "hw-0001=170,qa-x-a=0", "ever beyond the months: the opening figure");
  for (const [change, back, tag] of [
    ["UPDATE loans_by_month SET loans = 5 WHERE title_id = 'qa-x-a'", "UPDATE loans_by_month SET loans = 4 WHERE title_id = 'qa-x-a'", "audit-months,audit-total-months"],
    ["UPDATE loans_last_hour SET loans = 3", "UPDATE loans_last_hour SET loans = 2", "audit-hour"],
    ["UPDATE window_totals SET loans = loans + 1 WHERE kind = 'ever'", "UPDATE window_totals SET loans = loans - 1 WHERE kind = 'ever'", "audit-total-ever"],
    ["DELETE FROM window_totals WHERE kind = 'day'", "INSERT INTO window_totals VALUES ('day', '2026-06-30T23:00:00Z', 9, 0)", "audit-total-days"],
    ["INSERT INTO set_aside (loans, reason) VALUES (1, 'unreadable')", "DELETE FROM set_aside", "audit-aside"],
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
