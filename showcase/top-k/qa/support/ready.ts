import { mkdirSync } from "node:fs";
import type { FullConfig } from "@playwright/test";
import { desks, health, send } from "./api.ts";
import { BASE_URL, deskPassKey, K3D, PROJECT } from "./env.ts";
import { containers, unwell } from "./infra.ts";
import { within } from "./wait.ts";

// Before the first journey, and before each script: is what ACCEPTANCE.md starts from there? Says in plain words what is missing.

export default async function isThere(config?: FullConfig) {
  if (config?.metadata.reports) mkdirSync(config.metadata.reports, { recursive: true });
  deskPassKey();
  const meta = await send({ path: "/api/meta" });
  if (!meta.status) throw new Error(`setup: Nothing answers at ${BASE_URL}. Start Dueslip first: ${K3D ? "../deploy/k3d.sh" : "../run.sh"} up`);
  if (meta.body?.app !== "top-k" || !meta.body.demo || !meta.body.countingRoom) throw new Error(`setup: ${BASE_URL} is ${meta.body?.name}, demo ${meta.body?.demo ? "on" : "off"}, counting room ${meta.body?.countingRoom ? "on" : "off"}; the journeys need Dueslip with both`);
  const wrong = unwell(await containers());
  if (wrong.length) throw new Error(`setup: Project ${PROJECT} isn't whole: ${wrong.join("; ")}`);
  const { status, services } = await health();
  if (status !== "UP") throw new Error(`setup: Dueslip isn't ready: ${JSON.stringify(services)}`);
  await within(180, "setup: the stand-in's first loans are in (ready)", async () => (await desks.now()).ready, 1000);
}
