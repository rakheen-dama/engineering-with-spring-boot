// Where Halfstop is. Everything that differs between environments comes from the environment.
export const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";
/** Published files, and the upload door (contracts/media.md), as a browser reaches them. */
export const EDGE_URL = process.env.EDGE_URL ?? "http://localhost:31140";
export const DOOR_URL = process.env.DOOR_URL ?? "http://localhost:31123";
export const DYNAMODB_URL = process.env.DYNAMODB_URL ?? "http://127.0.0.1:31144";
export const SQS_URL = process.env.SQS_URL ?? "http://127.0.0.1:31145";
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-instagram";
/** QA_VIDEO=off: no videos of the browsers (checks/ uses it, to spare the laptop). */
export const VIDEO = process.env.QA_VIDEO !== "off";

/**
 * Looking up "localhost" took 5 s now and then on macOS, so helpers that connect themselves go to 127.0.0.1, where compose.yaml publishes the
 * ports, and say the original name as Host: the upload door's signatures cover it.
 */
export function direct(address: string | URL): { to: URL; host: string } {
  const to = new URL(address);
  const host = to.host;
  if (/(^|\.)localhost$/.test(to.hostname)) to.hostname = "127.0.0.1";
  return { to, host };
}
