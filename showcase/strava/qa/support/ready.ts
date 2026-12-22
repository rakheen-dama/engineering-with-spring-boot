import { mkdirSync } from "node:fs";
import type { FullConfig } from "@playwright/test";
import { Athlete, health, send } from "./api.ts";
import { BASE_URL, K3D, PROJECT } from "./env.ts";
import { containers, unwell } from "./stack.ts";
import { within } from "./wait.ts";

// Before the first journey, and before each script: is what ACCEPTANCE.md starts from there? Says in plain words what is missing.

export default async function isThere(config?: FullConfig) {
  if (config?.metadata.reports) mkdirSync(config.metadata.reports, { recursive: true });
  const meta = await send("GET", "/api/meta").catch(() => {
    throw new Error(`setup: Nothing answers at ${BASE_URL}. Start Fellmark first: ${K3D ? "../deploy/k3d.sh" : "../run.sh"} up`);
  });
  if (meta.body?.app !== "strava" || !meta.body.demo) throw new Error(`setup: ${BASE_URL} is ${meta.body?.name}, demo ${meta.body?.demo ? "on" : "off"}; the journeys need Fellmark with the demo on`);
  const { status, services } = await health();
  if (status !== "UP") throw new Error(`setup: Fellmark isn't ready: ${JSON.stringify(services)}`);
  const wrong = unwell(await containers());
  if (wrong.length) throw new Error(`setup: Project ${PROJECT} isn't whole: ${wrong.join("; ")}`);
  const [ada, ben, cleo] = ["ada", "ben", "cleo"].map((id) => new Athlete(id));
  await within(180, "the companions have introduced everybody (seeded)", async () => (await ada.json("GET", "/api/companions")).seeded, 1000);
  const stands = { "ada and ben": await ada.stands("ben"), "ben and ada": await ben.stands("ada"), "cleo and ada": await cleo.stands("ada"), "cleo and ben": await cleo.stands("ben") };
  if (JSON.stringify(Object.values(stands)) !== JSON.stringify(["friends", "friends", null, null])) throw new Error(`setup: Ada and Ben must be friends, and Cleo a stranger to both. They are: ${JSON.stringify(stands)}`);
}
