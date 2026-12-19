import { mkdirSync } from "node:fs";
import type { FullConfig } from "@playwright/test";
import { BASE_URL, PROJECT } from "./env";
import { docker } from "./stack";

// Before the first journey: is there something to test? Says in plain words what is missing.

export default async function ready(config: FullConfig) {
  process.env.QA_INVOCATION = new Date().toISOString();
  mkdirSync(config.metadata.reports, { recursive: true });
  const ask = async (path: string) => {
    const answer = await fetch(`${BASE_URL}${path}`, { signal: AbortSignal.timeout(10_000) }).catch(() => null);
    if (!answer) throw new Error(`Nothing answers at ${BASE_URL}. Start Benchreel first: ../run.sh up`);
    return answer.json();
  };
  const health = await ask("/api/system/health");
  if (health.status !== "UP") throw new Error(`Benchreel isn't ready: ${JSON.stringify(health.services)}`);
  const meta = await ask("/api/meta");
  if (meta.app !== "youtube" || !meta.people) throw new Error(`${BASE_URL} is ${meta.name}, switcher ${meta.people ? "on" : "off"}; the journeys need Benchreel with the switcher on`);
  const running = (await docker(["ps", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--format", '{{.Label "com.docker.compose.service"}}'])).split("\n");
  const needed = ["gateway", "video-service", "processing-service", "postgres", "redis", "rustfs", "storage-events", "edge", "temporal"];
  const missing = needed.filter((s) => !running.includes(s));
  if (missing.length) throw new Error(`Not running in project ${PROJECT}: ${missing.join(", ")}`);
}
