import { existsSync, readFileSync } from "node:fs";
import path from "node:path";

// Where the app is, and its generated secrets: from the environment, else from the .env that run.sh wrote. A secret is
// used and never printed.

export const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";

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
  fromFile ??= existsSync(file) ? parseEnv(readFileSync(file, "utf8")) : {};
  const value = process.env[name] ?? fromFile[name];
  if (!value) throw new Error(`${name} is neither in the environment nor in ${file} (run.sh up writes it)`);
  return value;
}
