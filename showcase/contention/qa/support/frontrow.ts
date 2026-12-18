import { execFileSync } from "node:child_process";
import { expect, type Page } from "@playwright/test";
import { Api } from "./api";
import { service } from "./infra";

// Frontrow's own QA helpers: events, the UI's moves, the ledger check, and what only the outside can see (the app's
// log, its metrics, its database going away).

const env = process.env.QA_ENV ?? "local";
const context = process.env.KUBE_CONTEXT ?? "k3d-showcase";
const namespace = "showcase-contention";

const run = (cmd: string, args: string[]) => execFileSync(cmd, args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], maxBuffer: 64 << 20 });
const kubectl = (...args: string[]) => run("kubectl", ["--context", context, "-n", namespace, ...args]);

export interface Stats {
  seats: { total: number; available: number; held: number; sold: number; tickets: number; soldTwice: number };
  standing: { stock: number; onHand: number; held: number; tickets: number; pool: number; poolCap: number };
  orders: { heldOrders: number; paidOrders: number; tickets: number };
  buyer: { paid: number; held: number; limit: number } | null;
  ok: boolean;
  problems: string[];
}

/** A name no other run has used. */
export const unique = (name: string) => `${name} ${Date.now().toString(36)}`;

/** Creates an event through the API and returns its id. */
export async function newEvent(api: Api, name: string, rows: number, seatsPerRow: number, standing = 0): Promise<number> {
  return (await api.post<{ id: number }>("/api/events", { name: unique(name), rows, seatsPerRow, standing })).id;
}

export async function stats(api: Api, event: number, buyer?: string): Promise<Stats> {
  return api.get<Stats>(`/api/events/${event}/stats${buyer ? `?buyer=${buyer}` : ""}`);
}

/** The invariant at the end of every journey. Recomputed here, not only read from the app's own verdict. */
export async function ledgerCheck(api: Api, event: number): Promise<Stats> {
  const s = await stats(api, event);
  expect(s.seats.soldTwice, "seats with more than one ticket").toBe(0);
  expect(s.seats.sold, "sold seats = seat tickets").toBe(s.seats.tickets);
  expect(s.standing.tickets, "standing tickets within the stock").toBeLessThanOrEqual(s.standing.stock);
  expect(s.standing.pool, "pool rows within the cap").toBeLessThanOrEqual(s.standing.poolCap);
  expect(s.problems).toEqual([]);
  return s;
}

export async function become(page: Page, buyer: string) {
  await page.getByTestId("buyer").fill(buyer);
  await page.getByTestId("buyer").press("Enter");
  await expect(page.getByTestId("buyer")).toHaveAttribute("data-buyer", buyer);
}

export async function openEvent(page: Page, event: number, buyer: string) {
  await page.goto(`/#/event?id=${event}`);
  await become(page, buyer);
  await expect(page.getByTestId("event-title")).toBeVisible();
}

export const seat = (page: Page, label: string) => page.getByTestId(`seat-${label}`);

/** Picks seats on the map (and standing tickets with them) and holds them; ends on Checkout. Returns the order's id. */
export async function holdSeats(page: Page, labels: string[], standing = 0): Promise<string> {
  for (const label of labels) await seat(page, label).click();
  if (standing) await page.getByTestId("with-standing").selectOption(String(standing));
  await page.getByTestId("hold-seats").click();
  await expect(page.getByTestId("countdown")).toBeVisible();
  return (await page.getByTestId("order-id").textContent())!;
}

/** The countdown on Checkout, in seconds. */
export async function secondsLeft(page: Page): Promise<number> {
  const [m, s] = (await page.getByTestId("countdown").textContent())!.split(":").map(Number);
  return m * 60 + s;
}

export interface CrowdRun {
  scenario: string;
  buyers: number;
  quantity?: number;
  seat?: string;
  customer?: string;
}

/** Sends a crowd from the Crowd screen, waits for it, and returns what the buyers were told. */
export async function sendCrowd(page: Page, event: number, what: CrowdRun) {
  await page.goto(`/#/crowd?event=${event}`);
  await expect(page.getByTestId("crowd-event")).toHaveValue(String(event));
  await page.getByTestId("crowd-scenario").selectOption(what.scenario);
  await page.getByTestId("crowd-buyers").fill(String(what.buyers));
  if (what.seat) await page.getByTestId("crowd-seat").fill(what.seat);
  if (what.quantity) await page.getByTestId("crowd-quantity").fill(String(what.quantity));
  if (what.customer) await page.getByTestId("crowd-customer").fill(what.customer);
  await page.getByTestId("crowd-run").click();
  await expect(page.getByTestId("ledger-check")).toBeVisible({ timeout: 60_000 });
  await expect(page.getByTestId("crowd-status")).toHaveText("done");
  const number = async (id: string) => Number(await page.getByTestId(id).textContent());
  const told = {
    held: await number("told-held"),
    taken: await number("told-taken"),
    soldOut: await number("told-sold-out"),
    limitReached: await number("told-limit-reached"),
    error: await number("told-error"),
    paid: await number("crowd-paid"),
  };
  console.log(`  ${what.scenario}: ${JSON.stringify(told)}`);
  return told;
}

/** frontrow.retries over every reason, summed over the app's pods, from its Prometheus endpoint. */
export async function retries(): Promise<number> {
  let text = "";
  if (env === "k3d") {
    for (const pod of servingPods()) text += onPod(pod, "/actuator/prometheus");
  } else {
    text = await (await fetch("http://localhost:31150/actuator/prometheus")).text();
  }
  const lines = text.split("\n").filter((l) => l.startsWith("frontrow_retries_total{"));
  expect(lines.length, "the metric is there").toBeGreaterThan(0);
  return lines.reduce((sum, l) => sum + Number(l.split(" ").pop()), 0);
}

/** The app's log since a moment. */
export function appLog(since: Date): string {
  const at = since.toISOString();
  return env === "k3d"
    ? kubectl("logs", "-l", "app.kubernetes.io/name=app", `--since-time=${at}`, "--tail=-1")
    : execFileSync("sh", ["-c", `docker logs --since ${at} showcase-contention-app-1 2>&1`], { encoding: "utf8", maxBuffer: 64 << 20 });
}

/** The app pods the Gateway sends traffic to (k3d). */
function servingPods(): string[] {
  const pods = JSON.parse(kubectl("get", "pods", "-l", "app.kubernetes.io/name=app", "-o", "json")).items as any[];
  return pods
    .filter((p) => !p.metadata.deletionTimestamp && p.status.conditions?.some((c: any) => c.type === "Ready" && c.status === "True"))
    .map((p) => p.metadata.name);
}

const onPod = (pod: string, path: string) => kubectl("get", "--raw", `/api/v1/namespaces/${namespace}/pods/${pod}:8081/proxy${path}`);

/** What /actuator/health/readiness on the management port says; on k3d, of every pod that serves. */
export async function ready(): Promise<boolean> {
  if (env === "k3d") {
    const pods = servingPods();
    return pods.length > 0 && pods.every((pod) => {
      try {
        return JSON.parse(onPod(pod, "/actuator/health/readiness")).status === "UP";
      } catch {
        return false; // DOWN is a 503, which kubectl reports as an error
      }
    });
  }
  const r = await fetch("http://localhost:31150/actuator/health/readiness").catch(() => null);
  return r !== null && r.ok && ((await r.json()) as { status: string }).status === "UP";
}

/** The database: a container locally; on k3d a CloudNativePG cluster, which hibernation stops and starts. */
export const database = {
  stop() {
    if (env === "k3d") {
      kubectl("annotate", "--overwrite", "cluster.postgresql.cnpg.io/contention-pg", "cnpg.io/hibernation=on");
      kubectl("wait", "--for=delete", "pod", "-l", "cnpg.io/cluster=contention-pg", "--timeout=90s"); // gone, as after `docker stop`
    } else service("contention", "postgres").stop();
  },
  start() {
    if (env === "k3d") kubectl("annotate", "--overwrite", "cluster.postgresql.cnpg.io/contention-pg", "cnpg.io/hibernation=off");
    else service("contention", "postgres").start();
  },
};
