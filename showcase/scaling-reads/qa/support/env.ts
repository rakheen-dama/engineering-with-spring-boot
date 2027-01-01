import dns from "node:dns";

// Where Thistlewick is. Everything that differs between environments comes from the environment.
const env = process.env.QA_ENV ?? "local";
if (!["local", "k3d"].includes(env)) throw new Error(`QA_ENV is local or k3d, not ${env}`);
/** On the k3d cluster (../deploy), instead of compose. */
export const K3D = env === "k3d";
export const BASE_URL = process.env.BASE_URL ?? (K3D ? "http://scaling-reads.localhost:38080" : "http://127.0.0.1:31100");
/** The compose project: its containers are <PROJECT>-<service>-1. On k3d the namespace. */
export const PROJECT = "showcase-scaling-reads";

// Browsers know by themselves that *.localhost is this machine. Node asks macOS, which can take 5 s to say so: longer than
// some journeys allow for the whole answer.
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
