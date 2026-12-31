import { readdirSync } from "node:fs";
import { join } from "node:path";

/** The migrations in a folder, in the order in which Flyway applies them: by version, so V10 comes after V2. */
export const migrations = (folder: string): string[] => {
  const version = (name: string) => /^V(\d+(?:[._]\d+)*)__.+\.sql$/.exec(name)?.[1].split(/[._]/).map(Number);
  return readdirSync(folder).flatMap((name) => (version(name) ? [{ name, version: version(name)! }] : [])).sort((a, b) => {
    const at = a.version.findIndex((n, i) => n !== (b.version[i] ?? 0));
    return at < 0 ? a.version.length - b.version.length : a.version[at] - (b.version[at] ?? 0);
  }).map(({ name }) => join(folder, name));
};
