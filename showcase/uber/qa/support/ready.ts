import { mkdirSync } from "node:fs";
import type { FullConfig } from "@playwright/test";
import { Dispatcher, health, send } from "./api.ts";
import { BASE_URL, K3D, PROJECT } from "./env.ts";
import { containers, unwell } from "./infra.ts";
import { within } from "./wait.ts";

// Before the first journey, and before each script: is what ACCEPTANCE.md starts from there? Says in plain words what is missing.

export default async function isThere(config?: FullConfig) {
  if (config?.metadata.reports) mkdirSync(config.metadata.reports, { recursive: true });
  const meta = await send({ method: "GET", path: "/api/meta" }).catch(() => {
    throw new Error(`setup: Nothing answers at ${BASE_URL}. Start Kerbline first: ${K3D ? "../deploy/k3d.sh" : "../run.sh"} up`);
  });
  if (meta.body?.app !== "uber" || !meta.body.demo) throw new Error(`setup: ${BASE_URL} is ${meta.body?.name}, demo ${meta.body?.demo ? "on" : "off"}; the journeys need Kerbline with the demo on`);
  const wrong = unwell(await containers());
  if (wrong.length) throw new Error(`setup: ${K3D ? "Kerbline on k3d" : `Project ${PROJECT}`} isn't whole: ${wrong.join("; ")}`);
  const { status, services } = await health();
  if (status !== "UP") throw new Error(`setup: Kerbline isn't ready: ${JSON.stringify(services)}`);
  await within(120, "setup: the city has introduced everybody (ready)", async () => (await new Dispatcher().city()).ready, 1000);
}
