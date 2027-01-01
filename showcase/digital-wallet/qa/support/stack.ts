import { spawnSync } from "node:child_process";
import { inPostgres } from "./cluster.ts";
import { K3D } from "./env.ts";

// What only the outside can see: the databases, as their administrator. Through docker on compose, through kubectl on k3d.

export const APP = "digital-wallet";
export type Database = "wallet" | "funding" | "notification" | "outside";
export const container = (service: string) => `showcase-${APP}-${service}-1`;

/** In psql. Rows of columns, as text. */
export function sql(database: Database, query: string): string[][] {
  const psql = ["psql", "-U", "postgres", "-d", database, "-X", "-q", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", "-c", query];
  const [command, args] = K3D ? ["kubectl", inPostgres(...psql)] : ["docker", ["exec", container("postgres"), ...psql]];
  const result = spawnSync(command, args, { encoding: "utf8", maxBuffer: 1 << 26, timeout: 60_000, stdio: ["ignore", "pipe", "pipe"] });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`psql in ${database}: exit ${result.status}: ${result.stderr.slice(-500)}`);
  return result.stdout.split("\n").filter(Boolean).map((line) => line.split("\t"));
}

export function number(database: Database, query: string): number {
  const rows = sql(database, query);
  const value = Number(rows[0]?.[0] || NaN);
  if (rows.length !== 1 || !Number.isFinite(value)) throw new Error(`not one number: ${JSON.stringify(rows)}`);
  return value;
}

/** Ids and handles go into SQL as they are, so they must look like it. */
export function checked(value: string): string {
  if (!/^[0-9A-Za-z][0-9A-Za-z_:-]*$/.test(value)) throw new Error(`neither an id nor a handle: ${value}`);
  return value;
}

/**
 * Deadlocks Postgres has reported for the wallet's database since it began. A backend that goes idle right after one
 * reports it up to 10 s late, so wait REPORTED_MS after the work before reading it.
 */
export const deadlocks = () => number("wallet", "SELECT deadlocks FROM pg_stat_database WHERE datname = 'wallet'");
export const REPORTED_MS = 11_000;

export const accountOf = (handle: string) => {
  const id = sql("wallet", `SELECT id FROM accounts WHERE handle = '${checked(handle)}'`)[0]?.[0];
  if (!id) throw new Error(`no account for ${handle}`);
  return checked(id);
};

/** Payments between two people, both ways: how many movements, and how many different keys made them. */
export function paymentsBetween(one: string, two: string): { movements: number; keys: number } {
  const [a, b] = [accountOf(one), accountOf(two)];
  const [movements, keys] = sql("wallet", `SELECT count(*), count(DISTINCT (key_owner, idempotency_key)) FROM movements
    WHERE kind = 'transfer' AND (from_account, to_account) IN (('${a}', '${b}'), ('${b}', '${a}'))`)[0].map(Number);
  return { movements, keys };
}

/** Everything about what a shop was paid, from three places: its movements, its balance, and its customers' money. */
export function shopBooks(handle: string) {
  const shop = accountOf(handle);
  const [movements, received, keysUsedTwice, balance, customersLost] = sql("wallet", `
    WITH paid AS (SELECT * FROM movements WHERE to_account = '${shop}' AND kind = 'transfer'),
         customers AS (SELECT DISTINCT from_account AS id FROM paid)
    SELECT (SELECT count(*) FROM paid),
           (SELECT coalesce(sum(amount), 0) FROM paid),
           (SELECT count(*) FROM (SELECT FROM paid GROUP BY key_owner, idempotency_key HAVING count(*) > 1) AS twice),
           (SELECT sum(amount) FROM balances WHERE account_id = '${shop}'),
           -- what they were ever given, less what they paid others, less what they still have
           (SELECT coalesce(sum(amount), 0) FROM movements WHERE to_account IN (SELECT id FROM customers))
         - (SELECT coalesce(sum(amount), 0) FROM movements WHERE from_account IN (SELECT id FROM customers) AND to_account <> '${shop}')
         - (SELECT coalesce(sum(amount), 0) FROM balances WHERE account_id IN (SELECT id FROM customers))`)[0].map(Number);
  return { movements, received, keysUsedTwice, balance, customersLost };
}
