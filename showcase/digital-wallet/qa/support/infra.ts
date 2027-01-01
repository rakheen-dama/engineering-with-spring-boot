import { execFileSync } from "node:child_process";
import { K3D } from "./env.ts";

// Failure injection from outside the app (showcase/CLAUDE.md: no demo hooks in main code): a service is a compose container,
// showcase-<app>-<service>-1. On compose only: on k3d nothing is stopped or killed, and fixtures.ts skips the journeys that do.

function docker(...args: string[]) {
  if (K3D) throw new Error(`nothing is stopped or killed on k3d: docker ${args.join(" ")}`);
  return execFileSync("docker", args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
}

export function service(app: string, name: string) {
  const container = `showcase-${app}-${name}-1`;
  return {
    /** Stops it cleanly (SIGTERM, graceful shutdown). The services take up to 20 s; docker's own 10 s would cut them off. */
    stop(graceSeconds = 30) {
      docker("stop", "-t", String(graceSeconds), container);
    },
    /** Kills it without warning (SIGKILL): no graceful shutdown, in-flight work is lost. */
    kill() {
      docker("kill", container);
    },
    start() {
      docker("start", container);
    },
  };
}
