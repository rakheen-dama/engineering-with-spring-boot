// Where Benchreel is. Everything that differs between environments comes from the environment.
export const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";
/** Watching (contracts/edge.md) and the upload door (contracts/storage.md), as a browser reaches them. */
export const EDGE_URL = process.env.EDGE_URL ?? "http://localhost:31140";
export const DOOR_URL = process.env.DOOR_URL ?? "http://localhost:31123";
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-youtube";
/** Addresses inside the compose networks, as contracts/README.md names them. */
export const INSIDE = {
  videoService: "http://video-service:31101",
  videoMetrics: "http://video-internal:31151/actuator/prometheus",
  relay: "http://storage-events:8080",
  storage: "http://localhost:9000", // from storage's own container
};

/** One per `npx playwright test`; set by support/ready.ts, inherited by the workers. */
export const invocation = () => process.env.QA_INVOCATION ?? "by-hand";
