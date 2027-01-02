import { existsSync } from "node:fs";
import path from "node:path";
import { ensureMedia } from "../dev/media.ts";

export default async function setup() {
  if (!existsSync(path.resolve(import.meta.dirname, "../dist/index.html"))) throw new Error("no dist/: npm run build first");
  await ensureMedia();
}
