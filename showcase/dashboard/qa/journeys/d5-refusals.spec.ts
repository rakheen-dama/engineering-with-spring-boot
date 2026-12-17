import { expect, test } from "@playwright/test";
import { actionIds, awaitIdle, BASE, ensureNothingRunning, post, saveActions, scriptsRunning, sh, trySh } from "../support/machine";

saveActions();

/** A raw request, exactly as written (curl --path-as-is): status and content type. */
function curl(method: string, path: string, headers: string[] = [], body?: string): { status: number; type: string } {
  const args = ["-s", "--path-as-is", "-o", "/dev/null", "-w", "%{http_code} %{content_type}", "-X", method];
  for (const h of headers) args.push("-H", h);
  if (body) args.push("-H", "Content-Type: application/json", "--data", body);
  const out = sh("curl", [...args, `${BASE}${path}`]).trim().split(" ");
  return { status: Number(out[0]), type: out[1] ?? "" };
}

const own = [`Origin: ${BASE}`, "X-Showcase-Dashboard: 1"];

test("D5 refused requests run nothing", async ({ request }) => {
  ensureNothingRunning();
  await awaitIdle(request);
  const before = await actionIds(request);
  const nothingRan = async () => {
    expect(await actionIds(request)).toEqual(before);
    expect(scriptsRunning()).toEqual([]);
  };

  // 1
  const nope = curl("POST", "/api/apps/nope/start", own, '{"env":"local","replace":false}');
  expect(nope).toEqual({ status: 404, type: "application/problem+json" });
  await nothingRan();
  // 2
  const encoded = curl("POST", "/api/apps/..%2Fwebhooks/start", own, '{"env":"local","replace":true}');
  expect(encoded.status).toBeGreaterThanOrEqual(400);
  expect(encoded.status).toBeLessThan(500);
  expect(encoded.type).toContain("application/problem+json");
  const prod = curl("POST", "/api/apps/webhooks/start", own, '{"env":"prod"}');
  expect(prod.status).toBeGreaterThanOrEqual(400);
  expect(prod.status).toBeLessThan(500);
  expect(prod.type).toContain("application/problem+json");
  await nothingRan();
  // 3
  expect(curl("POST", "/api/apps/webhooks/start", ["Origin: http://evil.example", "X-Showcase-Dashboard: 1"], '{"env":"local"}').status).toBe(403);
  expect(curl("POST", "/api/apps/webhooks/start", [`Origin: ${BASE}`], '{"env":"local"}').status).toBe(403);
  await nothingRan();
  // 4
  expect(curl("GET", "/api/state", ["Host: evil.localhost:31000"]).status).toBe(421);
  await nothingRan();
  // 6
  const listening = trySh("lsof", ["-nP", "-iTCP:31000", "-sTCP:LISTEN"]).out.split("\n").slice(1).filter(Boolean);
  expect(listening.length).toBeGreaterThan(0);
  for (const line of listening) expect(line).toContain("127.0.0.1:31000");

  // 5: a second Start while an action runs
  const first = await post(request, "/api/apps/webhooks/start", { env: "local", replace: false, build: false });
  expect(first.status()).toBe(202);
  const second = await post(request, "/api/apps/webhooks/start", { env: "k3d", replace: true, build: false });
  expect(second.status()).toBe(409);
  const problem = await second.json();
  expect(problem.detail).toContain("an action is running: start webhooks (local)");
  expect(problem.runningAction.id).toBe((await first.json()).actionId);
  expect((await actionIds(request)).length).toBe(before.length + 1);
  await awaitIdle(request, 5 * 60_000);
  sh("showcase/webhooks/run.sh", ["down"]);
});
