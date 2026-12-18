import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { expect, test, type APIRequestContext } from "@playwright/test";

// The machine the dashboard drives: the repo's scripts and the tools, run the way a person in a terminal would, and
// the dashboard's API called the way its own page does (Origin + X-Showcase-Dashboard).

export const REPO = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../..");
export const BASE = process.env.BASE_URL ?? "http://127.0.0.1:31000";
const run = process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-local`;
export const REPORTS = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "reports", run);

export function sh(cmd: string, args: string[], timeoutMs = 10 * 60_000): string {
  return execFileSync(cmd, args, { cwd: REPO, encoding: "utf8", timeout: timeoutMs, stdio: ["ignore", "pipe", "pipe"] });
}

export function trySh(cmd: string, args: string[], timeoutMs = 60_000): { ok: boolean; out: string } {
  try {
    return { ok: true, out: sh(cmd, args, timeoutMs) };
  } catch (e) {
    const err = e as { stdout?: string; stderr?: string };
    return { ok: false, out: `${err.stdout ?? ""}${err.stderr ?? ""}` };
  }
}

/** Compose projects named showcase-* with a running container. */
export function composeRunning(all = false): string[] {
  const out = trySh("docker", ["compose", "ls", ...(all ? ["-a"] : []), "--format", "json"]).out || "[]";
  return (JSON.parse(out) as { Name: string; Status: string }[])
    .filter((p) => p.Name.startsWith("showcase-") && (all || p.Status.includes("running")))
    .map((p) => p.Name);
}

/** Helm releases in showcase-* namespaces on the k3d-showcase context. */
export function k3dReleases(): string[] {
  const r = trySh("helm", ["list", "-A", "-o", "json", "--kube-context", "k3d-showcase"]);
  if (!r.ok) return [];
  return (JSON.parse(r.out) as { name: string; namespace: string }[])
    .filter((x) => x.namespace.startsWith("showcase-"))
    .map((x) => `${x.namespace}/${x.name}`);
}

/** Leaves nothing running, from the terminal (the journey's setup, not part of what it checks). */
export function ensureNothingRunning() {
  if (composeRunning(true).includes("showcase-webhooks")) sh("showcase/webhooks/run.sh", ["down"]);
  if (k3dReleases().length > 0) sh("showcase/webhooks/deploy/k3d.sh", ["down"]);
}

export async function post(request: APIRequestContext, p: string, body: unknown, headers: Record<string, string> = {}) {
  return request.fetch(`${BASE}${p}`, {
    method: "POST",
    data: body,
    failOnStatusCode: false,
    headers: { Origin: BASE, "X-Showcase-Dashboard": "1", "Content-Type": "application/json", ...headers },
  });
}

export async function getJson<T = any>(request: APIRequestContext, p: string): Promise<T> {
  const r = await request.get(`${BASE}${p}`, { failOnStatusCode: false });
  expect(r.ok(), `GET ${p} -> ${r.status()}`).toBeTruthy();
  return (await r.json()) as T;
}

export async function actionIds(request: APIRequestContext): Promise<string[]> {
  return (await getJson<{ id: string }[]>(request, "/api/actions")).map((a) => a.id);
}

export async function awaitIdle(request: APIRequestContext, timeoutMs = 15 * 60_000) {
  await expect.poll(async () => (await getJson(request, "/api/state")).action, { timeout: timeoutMs, intervals: [1000] }).toBeNull();
}

/** Something that runs commands in the dashboard's name: the run.sh / k3d.sh processes running now. */
export function scriptsRunning(): string[] {
  const r = trySh("pgrep", ["-fl", "showcase/.*/(run|k3d)\\.sh"]);
  return r.ok ? r.out.split("\n").filter(Boolean) : [];
}

/** A process holding a port, like another program would. */
export function holdPort(port: number): ChildProcess {
  return spawn("python3", ["-m", "http.server", String(port), "--bind", "127.0.0.1"], { stdio: "ignore" });
}

/** After each journey: every action the dashboard ran, with its output, into the report folder (for the observer). */
export function saveActions() {
  test.afterEach(async ({ request }, info) => {
    try {
      const list = await getJson<{ id: string }[]>(request, "/api/actions");
      const details = await Promise.all(list.map((a) => getJson(request, `/api/actions/${a.id}`)));
      mkdirSync(path.join(REPORTS, "actions"), { recursive: true });
      writeFileSync(path.join(REPORTS, "actions", `${info.title.split(" ")[0]}.json`), JSON.stringify(details, null, 2));
    } catch {
      /* the dashboard is down: nothing to save */
    }
  });
}
