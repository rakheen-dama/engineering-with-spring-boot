import { inPostgres } from "./cluster.ts";
import { K3D } from "./env.ts";
import { container, docker } from "./infra.ts";
import { within } from "./wait.ts";

// Looking into the four shards (contracts/counting.md, "The shards"), and closing one. As postgres, through psql in its container (on k3d: in its pod).

export const SHARDS = [0, 1, 2, 3];
export const database = (shard: number) => `loans_${shard}`;

/** Rows of columns, as text; null is empty. Values go in as :'name'. */
export async function sql(db: string, query: string, values: Record<string, string> = {}): Promise<string[][]> {
  const given = Object.entries(values).flatMap(([k, v]) => ["-v", `${k}=${v}`]);
  const [psql, input] = [["psql", "-U", "postgres", "-d", db, "-X", "-q", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", ...given], `${query.trim()};\n`];
  const out = await (K3D ? inPostgres(psql, input) : docker(["exec", "-i", container("postgres"), ...psql], { input }));
  return out.split("\n").filter(Boolean).map((line) => line.split("\t"));
}

/** Every table that holds loans by title. */
const TABLES = ["loans_by_minute", "loans_last_hour", "loans_by_hour", "loans_by_day", "loans_by_month", "loans_ever"];

/** Which of the titles that begin like this a shard has anywhere, and how often each was ever lent there. */
export async function titlesIn(shard: number, prefix: string): Promise<Map<string, number>> {
  const everywhere = TABLES.map((t) => `SELECT title_id FROM ${t} WHERE starts_with(title_id, :'prefix')`).join(" UNION ");
  const rows = await sql(database(shard), `/* titles */ SELECT t.title_id, coalesce(e.loans, 0) FROM (${everywhere}) t LEFT JOIN loans_ever e USING (title_id)`, { prefix });
  return new Map(rows.map(([id, loans]) => [id, Number(loans)]));
}

/** What isn't as "each title on exactly one shard" wants it. */
export function misplaced(shards: Map<string, number>[], titles: string[]): string[] {
  return titles.flatMap((t) => {
    const on = SHARDS.filter((s) => shards[s].has(t));
    return on.length === 1 ? [] : [`${t} is on ${on.length ? `shards ${on.join(" and ")}` : "no shard"}`];
  });
}

/** Nobody can connect to it any more, and whoever was connected is thrown out. */
export async function closeShard(shard: number) {
  const db = database(shard);
  await sql("postgres", `/* close */ ALTER DATABASE ${db} WITH ALLOW_CONNECTIONS false`);
  // A connection that was being made at that very moment may still have come through.
  await within(5, `setup: ${db} has no sessions left`, async () => {
    await sql("postgres", `/* end-sessions */ SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = :'db'`, { db });
    return (await sql("postgres", `/* sessions */ SELECT count(*) FROM pg_stat_activity WHERE datname = :'db'`, { db }))[0][0] === "0";
  });
}
export const openShard = async (shard: number) => void (await sql("postgres", `/* open */ ALTER DATABASE ${database(shard)} WITH ALLOW_CONNECTIONS true`));

/** The partition Kafka's producer gives a key: murmur2 of its bytes, without the sign, modulo the partitions. Checked against contracts/vectors/shards.json. */
export function shardOf(titleId: string, partitions = 4): number {
  const [data, m] = [Buffer.from(titleId), 0x5bd1e995];
  let h = 0x9747b28c ^ data.length;
  let i = 0;
  for (; i + 4 <= data.length; i += 4) {
    let k = Math.imul(data.readInt32LE(i), m);
    k ^= k >>> 24;
    h = Math.imul(h, m) ^ Math.imul(k, m);
  }
  const rest = data.length - i;
  if (rest === 3) h ^= data[i + 2] << 16;
  if (rest >= 2) h ^= data[i + 1] << 8;
  if (rest >= 1) h = Math.imul(h ^ data[i], m);
  h = Math.imul(h ^ (h >>> 13), m);
  return ((h ^ (h >>> 15)) & 0x7fffffff) % partitions;
}
