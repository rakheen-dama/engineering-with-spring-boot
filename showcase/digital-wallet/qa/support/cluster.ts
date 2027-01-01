import { execFileSync } from "node:child_process";

// Pennywell on the k3d cluster `showcase` (../../deploy), as far as the journeys that run there need it: the databases, as their
// administrator, and the generated secrets. Every call names its context, never the current one. Nothing here stops or kills
// anything: that is tried on compose only.

const NAMESPACE = "showcase-digital-wallet";
const kubectl = ["--context", "k3d-showcase", "-n", NAMESPACE];

/** The arguments of kubectl that run a command in Postgres' pod, whichever the cluster's read-write Service points at. */
export const inPostgres = (...command: string[]) => [...kubectl, "exec", "service/digital-wallet-pg-rw", "-c", "postgres", "--", ...command];

/** Where the digital-wallet-data chart keeps what .env has on compose: the Secret and its key. */
export function whereIs(name: string): { secret: string; key: string } {
  const role = /^(.+)_DB_PASSWORD$/.exec(name)?.[1];
  if (role) return { secret: `pennywell-db-${role.toLowerCase().replaceAll("_", "-")}`, key: "password" };
  return { secret: name.endsWith("_TOKEN") ? "pennywell-callers" : "pennywell-network", key: name };
}

/** Undefined if the Secret hasn't got it. */
export function clusterSecret(name: string): string | undefined {
  const { secret, key } = whereIs(name);
  const value = execFileSync("kubectl", [...kubectl, "get", "secret", secret, "-o", `jsonpath={.data.${key}}`], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], timeout: 30_000 });
  return value ? Buffer.from(value, "base64").toString("utf8") : undefined;
}
