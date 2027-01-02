import { mkdirSync } from "node:fs";
import type { FullConfig } from "@playwright/test";
import { health, send } from "./api.ts";
import { BASE_URL, PROJECT } from "./env.ts";
import { container, containers, unwell } from "./infra.ts";
import { samplesAreOver } from "./samples.ts";

// Before the first journey: is what ACCEPTANCE.md starts from there? Says in plain words what is missing.

export default async function isThere(config?: FullConfig) {
  if (config?.metadata.reports) mkdirSync(config.metadata.reports, { recursive: true });
  const meta = await send({ method: "GET", path: "/api/meta" }).catch(() => {
    throw new Error(`setup: Nothing answers at ${BASE_URL}. Start Halfstop first: ../run.sh up`);
  });
  if (meta.body?.app !== "instagram" || !meta.body.demo) throw new Error(`setup: ${BASE_URL} is ${meta.body?.name}, the switcher ${meta.body?.demo ? "on" : "off"}; the journeys need Halfstop with the switcher on`);
  const all = await containers();
  const wrong = unwell(all);
  if (wrong.length) throw new Error(`setup: Project ${PROJECT} isn't whole: ${wrong.join("; ")}`);
  const { status, services } = await health();
  if (status !== "UP") throw new Error(`setup: Halfstop isn't ready: ${JSON.stringify(services)}`);
  const samples = await samplesAreOver(Date.parse(all.find((c) => c.name === container("gateway"))!.startedAt));
  if (samples) console.log(`  ${samples}`);
}
