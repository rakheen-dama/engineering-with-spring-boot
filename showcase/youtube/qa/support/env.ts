import dns from "node:dns";

// Where Benchreel is. Everything that differs between environments comes from the environment.
const env = process.env.QA_ENV ?? "local";
if (!["local", "k3d"].includes(env)) throw new Error(`QA_ENV is local or k3d, not ${env}`);
/** On the k3d cluster (../../deploy), instead of compose. */
export const K3D = env === "k3d";
export const BASE_URL = process.env.BASE_URL ?? (K3D ? "http://youtube.localhost:38080" : "http://localhost:31100");
/** Watching (contracts/edge.md) and the upload door (contracts/storage.md), as a browser reaches them. */
export const EDGE_URL = process.env.EDGE_URL ?? (K3D ? "http://watch.youtube.localhost:38080" : "http://localhost:31140");
export const DOOR_URL = process.env.DOOR_URL ?? (K3D ? "http://upload.youtube.localhost:38080" : "http://localhost:31123");
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-youtube";
/** Addresses inside the compose networks, as contracts/README.md names them; on k3d a service listens on 8080. */
export const INSIDE = {
  videoService: K3D ? "http://video-service:8080" : "http://video-service:31101",
  videoMetrics: "http://video-internal:31151/actuator/prometheus",
  relay: "http://storage-events:8080",
  storage: "http://localhost:9000", // from storage's own container
};

// Browsers know by themselves that *.localhost is this machine. Node asks macOS, which can take 5 s to say so: longer than
// some journeys allow for the whole answer. Only k3d has such names.
const ours = (name: string) => name.endsWith(".localhost");
const here = { address: "127.0.0.1", family: 4 };
const lookup = dns.lookup as (...args: any[]) => void;
dns.lookup = ((name: string, ...rest: any[]) => {
  if (!ours(name)) return lookup(name, ...rest);
  const answer = rest.pop(), all = rest[0]?.all;
  process.nextTick(() => (all ? answer(null, [here]) : answer(null, here.address, here.family)));
}) as typeof dns.lookup;

/** One per `npx playwright test`; set by support/ready.ts, inherited by the workers. */
export const invocation = () => process.env.QA_INVOCATION ?? "by-hand";
