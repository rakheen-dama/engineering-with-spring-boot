import { BASE_URL, K3D } from "../support/env.ts";
import { containers, docker, metric, metrics, probe, queries, redis, redisMeanwhile, sql } from "../support/stack.ts";

// What the exploratory checks share. Run them one at a time, with nothing else heavy on the machine. QA_ENV=k3d: on the
// cluster (support/stack.ts has the differences).

export const BASE = BASE_URL;
export { containers, docker, K3D, metric, metrics, probe, queries, redis, redisMeanwhile, sql };
/** pause | unpause | kill | start, done to a service's container */
export const container = (verb, service) => containers[verb](service);
export const pause = (ms) => new Promise((r) => setTimeout(r, ms));

/** Waits until fn returns something truthy, at most this long. */
export async function until(what, fn, ms = 60_000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const value = await Promise.resolve().then(fn).catch(() => null);
    if (value) return value;
    await pause(20);
  }
  throw new Error(`not within ${ms} ms: ${what}`);
}

export async function ask(method, path, body, base = BASE) {
  const started = performance.now();
  const response = await fetch(base + path, {
    method, body: body && JSON.stringify(body), headers: { "Content-Type": "application/json" }, signal: AbortSignal.timeout(15_000),
  });
  const text = await response.text();
  return { status: response.status, json: text ? JSON.parse(text) : null, ms: Math.round(performance.now() - started) };
}

export async function newProduct(label, base = BASE) {
  const sku = `${label}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
  const added = await ask("POST", "/api/products", { sku, name: sku, description: "Made by an exploratory check.", price: 10, category: "pots" }, base);
  if (added.status !== 201) throw new Error(`no product: ${added.status} ${JSON.stringify(added.json)}`);
  return added.json.product.id;
}

export const cacheInUse = (base = BASE) => until("the cache is in use", async () => (await ask("GET", "/api/system/health", undefined, base)).json.services.cache === "UP");

/** A demo run, from its start to its tally. */
export async function play(what, base = BASE) {
  const started = await ask("POST", "/api/demo-visitors/runs", what, base);
  if (started.status !== 201) throw new Error(`no run: ${started.status} ${JSON.stringify(started.json)}`);
  return until("the run is over", async () => {
    const run = (await ask("GET", `/api/demo-visitors/runs/${started.json.id}`, undefined, base)).json;
    return run.done && run;
  }, 200_000);
}

export function report(checks) {
  for (const [what, ok, seen] of checks) console.log(`${ok ? "ok  " : "FAIL"} ${what}: ${seen}`);
  if (checks.some(([, ok]) => !ok)) process.exitCode = 1;
}
