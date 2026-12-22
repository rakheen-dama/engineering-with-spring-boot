// Where Fellmark is. Everything that differs between environments comes from the environment.
const env = process.env.QA_ENV ?? "local";
if (!["local", "k3d"].includes(env)) throw new Error(`QA_ENV is local or k3d, not ${env}`);
/** On the k3d cluster (../deploy), instead of compose. */
export const K3D = env === "k3d";
export const BASE_URL = process.env.BASE_URL ?? (K3D ? "http://strava.localhost:38080" : "http://localhost:31100");
/** The compose project: its containers are <PROJECT>-<service>-1. On k3d the namespace. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-strava";
