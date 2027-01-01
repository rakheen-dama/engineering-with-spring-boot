import dns from "node:dns";
import { readFileSync } from "node:fs";
import { clusterSecrets } from "./cluster.ts";

// Where Dueslip is. Everything that differs between environments comes from the environment.
const env = process.env.QA_ENV ?? "local";
if (!["local", "k3d"].includes(env)) throw new Error(`QA_ENV is local or k3d, not ${env}`);
/** On the k3d cluster (../deploy), instead of compose. */
export const K3D = env === "k3d";
export const BASE_URL = process.env.BASE_URL ?? (K3D ? "http://top-k.localhost:38080" : "http://127.0.0.1:31100");
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-top-k";
/** The network's zone (contracts/README.md, "Settings"). Every answer must name this one. */
export const ZONE = process.env.QA_ZONE ?? "Europe/London";

let fromCluster: string | undefined;
/** What desks' passes are signed with: from the environment, else from the app's .env, or on k3d from the cluster's Secrets. */
export function deskPassKey(): string {
  if (process.env.DESK_PASS_KEY) return process.env.DESK_PASS_KEY;
  if (K3D) {
    fromCluster ??= clusterSecrets().DESK_PASS_KEY;
    if (!fromCluster) throw new Error("setup: no DESK_PASS_KEY, neither in the environment nor in the cluster's Secrets: run ../deploy/k3d.sh up");
    return fromCluster;
  }
  try {
    const found = /^DESK_PASS_KEY=(\S+)$/m.exec(readFileSync(new URL("../../.env", import.meta.url), "utf8"));
    if (found) return found[1];
  } catch {
    // said below
  }
  throw new Error("setup: no DESK_PASS_KEY, neither in the environment nor in ../.env: run ../run.sh up");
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
