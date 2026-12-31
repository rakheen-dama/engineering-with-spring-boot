import { readFileSync } from "node:fs";

// Where Dueslip is. Everything that differs between environments comes from the environment.
export const BASE_URL = process.env.BASE_URL ?? "http://127.0.0.1:31100";
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-top-k";
/** The network's zone (contracts/README.md, "Settings"). Every answer must name this one. */
export const ZONE = process.env.QA_ZONE ?? "Europe/London";

/** What desks' passes are signed with: from the environment, else from the app's .env. */
export function deskPassKey(): string {
  if (process.env.DESK_PASS_KEY) return process.env.DESK_PASS_KEY;
  try {
    const found = /^DESK_PASS_KEY=(\S+)$/m.exec(readFileSync(new URL("../../.env", import.meta.url), "utf8"));
    if (found) return found[1];
  } catch {
    // said below
  }
  throw new Error("setup: no DESK_PASS_KEY, neither in the environment nor in ../.env: run ../run.sh up");
}
