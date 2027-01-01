import { execFileSync } from "node:child_process";
import { K3D, PROJECT } from "./env";

// Failure injection from outside the app (showcase/CLAUDE.md: no demo hooks in main code), on compose: a service is the container
// <PROJECT>-<service>-1. On k3d nothing is stopped or killed, and fixtures.ts skips the journeys that do.

function docker(...args: string[]) {
  if (K3D) throw new Error("services are stopped and killed on compose only");
  execFileSync("docker", args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
}

export function service(name: string) {
  const container = `${PROJECT}-${name}-1`;
  return {
    /** Stops it cleanly (SIGTERM, graceful shutdown). */
    stop: () => docker("stop", container),
    /** Kills it without warning (SIGKILL): no graceful shutdown, in-flight work is lost. */
    kill: () => docker("kill", container),
    start: () => docker("start", container),
  };
}
