import dns from "node:dns";
import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { clusterSecret } from "./cluster.ts";

// Where the app is, and its generated secrets: from the environment, else from the .env that run.sh wrote, or on k3d from the
// cluster's Secrets. A secret is used and never printed.

const env = process.env.QA_ENV ?? "local";
if (!["local", "k3d"].includes(env)) throw new Error(`QA_ENV is local or k3d, not ${env}`);
/** On the k3d cluster (../deploy), instead of compose. */
export const K3D = env === "k3d";
export const BASE_URL = process.env.BASE_URL ?? (K3D ? "http://digital-wallet.localhost:38080" : "http://localhost:31100");

export function parseEnv(text: string): Record<string, string> {
  const values: Record<string, string> = {};
  for (const line of text.split("\n")) {
    const match = /^([A-Z][A-Z0-9_]*)=(.*)$/.exec(line.trim());
    if (match) values[match[1]] = match[2];
  }
  return values;
}

const file = path.resolve(import.meta.dirname, "../../.env");
let fromFile: Record<string, string> | undefined;

export function secret(name: string): string {
  if (K3D) {
    const there = process.env[name] ?? clusterSecret(name);
    if (!there) throw new Error(`${name} is neither in the environment nor in the cluster's Secrets`);
    return there;
  }
  fromFile ??= existsSync(file) ? parseEnv(readFileSync(file, "utf8")) : {};
  const value = process.env[name] ?? fromFile[name];
  if (!value) throw new Error(`${name} is neither in the environment nor in ${file} (run.sh up writes it)`);
  return value;
}

// Browsers know by themselves that *.localhost is this machine. Node asks macOS, which can take 5 s to say so: longer than some
// journeys allow for the whole answer.
if (K3D) {
  const ours = (name: string) => name.endsWith(".localhost");
  const here = { address: "127.0.0.1", family: 4 };
  const lookup = dns.lookup as (...args: any[]) => void;
  dns.lookup = ((name: string, ...rest: any[]) => {
    if (!ours(name)) return lookup(name, ...rest);
    const answer = rest.pop(), all = rest[0]?.all;
    process.nextTick(() => (all ? answer(null, [here]) : answer(null, here.address, here.family)));
  }) as typeof dns.lookup;
  const promised = dns.promises.lookup as (...args: any[]) => Promise<any>;
  dns.promises.lookup = (async (name: string, options?: any) =>
    !ours(name) ? promised(name, options) : options?.all ? [here] : here) as typeof dns.promises.lookup;
}
