import { readFileSync } from "node:fs";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { expect, test } from "@playwright/test";
import { sameMoment } from "../support/api";
import { driverHasTwoOffers, driverHasTwoRides, neverTwo, notSettled, overlaps, rideHasTwoOffers } from "../support/books";
import { asContainers, inside, workload, WORKLOADS } from "../support/cluster";
import { area, away, destinationOf, metresBetween, typed } from "../support/geo";
import { cameBack, container, SERVICES, SETUP, unwell, type Container, type OfferRow, type RideRow } from "../support/infra";
import { by, first, left } from "../support/wait";

// What the checks of the journeys are made of: that each says yes to what is right and no to what isn't.

const S = 1000;
const offer = (id: string, ride: string, driver: string, from: number, answered: number | null, outcome: OfferRow["outcome"] = answered === null ? null : "DECLINED", expires = from + 10 * S): OfferRow =>
  ({ id, ride, driver, offeredAt: from, expiresAt: expires, answeredAt: answered, outcome });
const ride = (id: string, driver: string | null, matched: number | null, ended: number | null, status = "COMPLETED"): RideRow =>
  ({ id, fare: id, rider: `rider of ${id}`, status, driver, requestedAt: 0, matchBy: 60 * S, matchedAt: matched, endedAt: ended });

test("two at once: an overlap, one inside another, and one that never ended; not one that begins as the other ends", () => {
  const span = (from: number, to: number, of = "a") => ({ of, what: `${from}-${to}`, from, to });
  expect(overlaps([])).toEqual([]);
  expect(overlaps([span(0, 10), span(10, 20), span(20, 30)])).toEqual([]);
  expect(overlaps([span(20, 30), span(0, 10), span(5, 8, "b")]), "in any order, and each owner alone").toEqual([]);
  expect(overlaps([span(0, 10), span(9.999, 20)])).toHaveLength(1);
  expect(overlaps([span(0, 100), span(10, 20), span(30, 40)]), "a long one is remembered over a short one").toHaveLength(2);
  expect(overlaps([span(0, Infinity), span(1e9, 2e9)])[0]).toContain("while 0-Infinity was going on");
});

test("offers: open until answered or expired, whichever is first", () => {
  const right = [offer("1", "r", "eli", 0, null), offer("2", "r", "dee", 10 * S, 11 * S), offer("3", "r", "finn", 11 * S, 12 * S, "ACCEPTED")];
  expect(rideHasTwoOffers(right)).toEqual([]);
  expect(rideHasTwoOffers([right[0], { ...right[1], offeredAt: 9.9 * S }]), "before the silent one had expired").toHaveLength(1);
  expect(rideHasTwoOffers([right[1], { ...right[2], offeredAt: 10.9 * S }]), "before the no").toHaveLength(1);
  expect(rideHasTwoOffers([offer("1", "r", "eli", 0, 15 * S), offer("2", "r", "dee", 10 * S, null)]), "a no after its end doesn't make it longer").toEqual([]);
  expect(driverHasTwoOffers([offer("1", "r", "dee", 0, null), offer("2", "q", "dee", 5 * S, null)])).toHaveLength(1);
  expect(driverHasTwoOffers([offer("1", "r", "dee", 0, 2 * S, "WITHDRAWN"), offer("2", "q", "dee", 2 * S, null)])).toEqual([]);
  expect(neverTwo([offer("1", "r", "dee", 0, null, "WITHDRAWN")], []), "nobody can say when it ended").toEqual(["offer 1 is WITHDRAWN and has no answered_at"]);
});

test("rides: from the match to the end", () => {
  expect(driverHasTwoRides([ride("a", "dee", 0, 5), ride("b", "dee", 5, 9), ride("c", "eli", 1, 2), ride("d", null, null, 3), ride("e", null, null, 3)])).toEqual([]);
  expect(driverHasTwoRides([ride("a", "dee", 0, null, "MATCHED"), ride("b", "dee", 5, 9)])).toHaveLength(1);
  expect(notSettled([ride("a", "dee", 65 * S, 300 * S), ride("b", null, null, 65 * S, "NO_DRIVERS")], 65)).toEqual([]);
  expect(notSettled([ride("a", "dee", 65.1 * S, null), ride("b", null, null, null, "MATCHING")], 65)).toHaveLength(2);
});

test("places: so many metres away in every direction, and eight areas 40 km apart", () => {
  for (const name of ["J1", "J2", "J3", "J4", "J5", "J6", "J7", "J8"] as const) {
    for (const metres of [100, 300, 500, 1500, 5000]) for (const bearing of [0, 45, 90, 180, 270]) expect(Math.abs(metresBetween(area(name), away(area(name), metres, bearing)) - metres)).toBeLessThan(2);
    const trip = metresBetween(area(name), destinationOf(area(name)));
    expect(trip > 3000 && trip < 8000).toBe(true);
  }
  expect(metresBetween(area("J1"), area("J2"))).toBeGreaterThan(39_000);
  expect(typed({ lat: -26.2041, lng: 28.448121 })).toBe("-26.2041, 28.448121");
  const { pickup, cases } = JSON.parse(readFileSync(new URL("../../contracts/vectors/prices.json", import.meta.url), "utf8"));
  for (const c of cases) expect(Math.abs(metresBetween(pickup, c.destination) * 1.3 - c.metres), "the contract's earth").toBeLessThan(1.5);
});

test("containers: one that is missing, down, unhealthy, or came back by itself", () => {
  const all: Container[] = [...SERVICES, ...SETUP].map((s) => ({ name: container(s), status: SETUP.includes(s) ? "exited" : "running", health: s === "kafka" ? "healthy" : "", restarts: 0, startedAt: "a", exit: 0 }));
  const kafka = all.findIndex((c) => c.name === container("kafka"));
  const but = (change: Partial<Container>, i = kafka) => all.with(i, { ...all[i], ...change });
  expect(unwell(all)).toEqual([]);
  expect(unwell([])).toHaveLength(SERVICES.length);
  expect(unwell(all.toSpliced(kafka, 1))).toEqual([`${container("kafka")} isn't there`]);
  for (const change of [{ status: "exited", exit: 137 }, { health: "unhealthy" }, { health: "starting" }, { status: "paused" }]) expect(unwell(but(change)), JSON.stringify(change)).toHaveLength(1);
  expect(unwell(but({ exit: 1 }, all.length - 1)), "a setup job failed").toHaveLength(1);
  expect(cameBack(all, all)).toEqual([]);
  expect(cameBack(all, but({ restarts: 1, startedAt: "b" }))[0]).toContain("crashed and came back");
  expect(cameBack(all, all.toSpliced(kafka, 1))[0]).toContain("is gone");
});

test("pods, in the words of compose: ready, not ready, crashing, on its way out, and somebody else's", () => {
  const label = (name: string, more: Record<string, string> = {}) => ({ "app.kubernetes.io/name": name, ...more });
  const pod = (labels: Record<string, string>, { ready = true, state = { running: { startedAt: "a" } } as object, restartCount = 0, ...metadata } = {}) =>
    ({ metadata: { labels, ...metadata }, status: { phase: "Running", conditions: [{ type: "Ready", status: ready ? "True" : "False" }], containerStatuses: [{ state, restartCount }] } });
  const seen = (...items: object[]) => asContainers(JSON.stringify({ items }));
  expect(seen(pod(label("gateway")))).toEqual([{ name: "gateway", status: "running", health: "healthy", restarts: 0, startedAt: "a", exit: 0 }]);
  expect(seen(pod(label("gateway"), { ready: false }))[0].health).toBe("unhealthy");
  expect(seen(pod(label("city"), { ready: false, restartCount: 3, state: { waiting: { reason: "CrashLoopBackOff" } } }))[0]).toMatchObject({ status: "CrashLoopBackOff", restarts: 3 });
  expect(seen(pod(label("gateway"), { deletionTimestamp: "now" } as object), pod(label("netcheck")), pod({}), pod(label("temporal", { "app.kubernetes.io/component": "database" })))).toEqual([]);
  const stores = [{ "cnpg.io/cluster": "uber-pg", "app.kubernetes.io/name": "postgresql" }, label("kafka", { "strimzi.io/component-type": "kafka" }), label("entity-operator", { "strimzi.io/component-type": "entity-operator" }),
    label("valkey", { "app.kubernetes.io/instance": "valkey-2" }), label("temporal", { "app.kubernetes.io/component": "history" })];
  expect(stores.map(workload)).toEqual(["postgres", "kafka", "topic-operator", "redis-2", "temporal-history"]);
  expect(new Set(WORKLOADS).size).toBe(WORKLOADS.length);
  expect(inside("redis-3", ["id"]).join(" ")).toBe("--context k3d-showcase -n showcase-uber exec -i deployment/valkey-3 -c valkey -- id");
  expect(inside("postgres", ["psql"]).join(" ")).toContain("exec -i service/uber-pg-rw -c postgres -- psql");
});

test("waiting ends at its deadline, and an answer that comes after it is none", async () => {
  await expect(by(Date.now() + 200, "the moon is full", () => { throw new Error("cloudy"); }, 50)).rejects.toThrow(/the moon is full \(last error: cloudy\)/);
  expect(await by(Date.now() + 500, "at once", () => "yes")).toBe("yes");
  await expect(by(Date.now() + 100, "a slow yes", () => new Promise<boolean>((r) => setTimeout(() => r(true), 300)))).rejects.toThrow(/after the deadline/);
});

test("a limit that is over gets no last look, and says by how much", async () => {
  const ms = left(Date.now() + 1000, "the moon is full");
  expect(ms > 900 && ms <= 1000).toBe(true);
  expect(() => left(Date.now() - 1300, "the moon is full")).toThrow(/the limit was over 1\.3 s before it could be looked at: the moon is full/);
  let looks = 0;
  await expect(by(Date.now() - 1300, "the moon is full", () => ++looks)).rejects.toThrow(/over 1\.3 s before/);
  expect(looks).toBe(0);
});

test("the first of some, or why none", async () => {
  const no = (why: string) => Promise.reject(new Error(why));
  expect(await first([no("asleep"), Promise.resolve("eli")], "somebody")).toBe("eli");
  await expect(first([no("asleep"), no("away")], "somebody is asked")).rejects.toThrow("somebody is asked: asleep; away");
});

const listening = async (server: Server) => {
  await new Promise<void>((ok) => server.listen(0, "127.0.0.1", ok));
  return `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
};

test("requests at the same moment: all are open before the first is whole", async () => {
  let open = 0;
  const openWhenWhole: number[] = [];
  const server = createServer((q, r) => {
    open++;
    let text = "";
    q.on("data", (d) => (text += d)).on("end", () => {
      openWhenWhole.push(open);
      r.setHeader("Content-Type", "application/json").end(JSON.stringify({ got: JSON.parse(text).n, who: q.headers["x-acting-as"] }));
    });
  });
  const path = await listening(server); // a whole address goes where it says
  try {
    const answers = await sameMoment(Array.from({ length: 10 }, (_, n) => ({ as: "ben", method: "POST", path, body: { n } })));
    expect(answers.map((a) => a.body)).toEqual(Array.from({ length: 10 }, (_, got) => ({ got, who: "ben" })));
    expect(openWhenWhole, "none was whole before all ten had arrived").toEqual(Array(10).fill(10));
  } finally {
    server.close();
  }
});

// The driver's phone runs in a dedicated worker (contracts/phone.md): the journeys hear its pings, and could stop them.
test("a page's dedicated worker: its requests are heard, and can be routed", async ({ browser }) => {
  const arrived: string[] = [];
  const server = createServer((q, r) => {
    if (q.url === "/ping") arrived.push(q.method!);
    r.statusCode = q.url === "/ping" ? 204 : 200;
    r.setHeader("Content-Type", q.url === "/w.js" ? "text/javascript" : "text/html").end(q.url === "/w.js" ? `onmessage = () => fetch("/ping", { method: "POST" }).then((r) => postMessage(r.status), () => postMessage(0))` : "<!doctype html>");
  });
  const url = await listening(server);
  const context = await browser.newContext();
  try {
    const heard: number[] = [];
    context.on("response", (r) => { if (r.url().endsWith("/ping")) heard.push(r.status()); });
    const page = await context.newPage();
    await page.goto(url);
    const ping = () => page.evaluate(() => new Promise((ok) => {
      const w = ((window as any).w ??= new Worker("/w.js"));
      w.onmessage = (e: MessageEvent) => ok(e.data);
      w.postMessage(0);
    }));
    expect(await ping()).toBe(204);
    await expect.poll(() => heard).toEqual([204]);
    await context.route("**/ping", (route) => route.abort());
    expect([await ping(), arrived.length], "stopped on its way").toEqual([0, 1]);
  } finally {
    await context.close();
    server.close();
  }
});
