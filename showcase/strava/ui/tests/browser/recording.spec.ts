import { readFileSync } from "node:fs";
import { expect, test } from "./fixtures.ts";

test("a ride with a pause: recorded, saved, in the feed, and gone from the phone", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start();
  await phone.step(5);
  await page.getByTestId("pause").click();
  await expect(phone.recorder).toHaveAttribute("data-state", "PAUSED");
  const paused = await page.getByTestId("moving-time").getAttribute("data-value");
  const riding = phone.fed.length;
  await phone.step(3);
  expect(await page.getByTestId("moving-time").getAttribute("data-value")).toBe(paused);
  await page.getByTestId("resume").click();
  await phone.step(3);
  await page.getByTestId("finish").click();
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  await expect.poll(() => mock.of("ada").length).toBe(1);
  const [ride] = mock.of("ada");
  const fed = phone.fed.filter((_, i) => i < riding || i >= riding + 3);
  expect(ride.route.lat.map((lat, i) => [lat, ride.route.lon[i]])).toEqual(expect.arrayContaining(fed));
  expect(ride.route.lat).toHaveLength(fed.length);
  expect(ride.page.states.map((s) => s.state)).toEqual(["STARTED", "PAUSED", "STARTED", "COMPLETE"]);
  await expect.poll(phone.journal).toEqual({ recordings: [], entries: [] });

  await page.getByTestId(`saved-${ride.page.activityId}`).getByRole("link").click();
  await expect(page.getByTestId("route")).toHaveAttribute("data-kind", "full");
  await expect(page.getByTestId("route")).toHaveAttribute("data-points", String(fed.length));
  await page.getByRole("link", { name: "Feed", exact: true }).click();
  await page.getByTestId("feed-mine").click();
  await expect(page.getByTestId(`activity-${ride.page.activityId}`)).toHaveAttribute("data-meters", String(ride.page.distanceMeters));
});

test("no signal, and the tab is killed: it opens offline, goes on, and everything written down is saved once there is a network", async ({ phone, mock }) => {
  await phone.open();
  await phone.ready();
  await phone.start();
  await phone.step(3);
  await phone.context.setOffline(true);
  await phone.step(17);
  const before = phone.fed.length;
  await phone.kill();
  const killedAt = Date.now();
  const response = await phone.page.goto(mock.origin);
  expect(response!.fromServiceWorker()).toBe(true);
  await expect(phone.recorder).toHaveAttribute("data-state", "RECORDING");
  const kept = (await phone.journal()).entries.flatMap((e) => e.points.lat);
  expect(kept).toEqual(phone.fed.slice(0, kept.length).map(([lat]) => lat));
  // One a second here: what came in the last 10 s may be missing, and nothing else.
  expect(before - kept.length).toBeLessThanOrEqual(10);
  expect(killedAt).toBeGreaterThan(0);
  await phone.step(4);
  await phone.page.getByTestId("finish").click();
  await expect(phone.page.getByText("On this phone, waiting for signal.")).toBeVisible();
  const { entries, recordings } = await phone.journal();
  expect(recordings[0].status).toBe("finished");
  const points = entries.flatMap((e) => e.points.at);
  expect(points.length).toBeGreaterThanOrEqual(kept.length + 4);
  await phone.context.setOffline(false);
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.of("ada")[0].route.at).toEqual(points);
  await expect.poll(phone.journal).toEqual({ recordings: [], entries: [] });
});

test("killed while paused: it is still paused", async ({ phone, mock }) => {
  await phone.open();
  await phone.start();
  await phone.step(2);
  await phone.page.getByTestId("pause").click();
  await expect.poll(async () => (await phone.journal()).entries.length).toBe(2);
  await phone.kill();
  await phone.page.goto(mock.origin);
  await expect(phone.recorder).toHaveAttribute("data-state", "PAUSED");
});

test("killed between the server's work and its answer: saved once, by the next page", async ({ phone, mock }) => {
  let answer = () => {};
  const held = new Promise<void>((ok) => (answer = ok));
  let holding = 0;
  mock.hold = ({ method, path }) => (method === "PUT" && !path.includes("/points/") && holding++ === 0 ? held : undefined);
  await phone.open();
  await phone.start();
  await phone.step(3);
  await phone.page.getByTestId("finish").click();
  await expect.poll(() => holding).toBe(1);
  expect(mock.of("ada")).toHaveLength(1);
  await phone.kill();
  answer();
  await phone.page.goto(mock.origin);
  await expect.poll(() => holding).toBe(2);
  await expect.poll(phone.journal).toEqual({ recordings: [], entries: [] });
  expect(mock.of("ada")).toHaveLength(1);
  expect(mock.of("ada")[0].page.points).toBe(3);
});

test("the first answer to every request that saves gets lost: one activity", async ({ phone, mock }) => {
  const lost = new Set<string>();
  mock.instead = ({ method, path }) => (method === "PUT" && !lost.has(path) ? (lost.add(path), "lost") : undefined);
  await phone.open();
  await phone.start();
  await phone.step(2);
  await phone.page.getByTestId("finish").click();
  await expect(phone.page.getByText("Saved:")).toBeVisible();
  expect(lost.size).toBe(2);
  expect(mock.of("ada")).toHaveLength(1);
});

test("a ride goes on, and is saved as Ada's, while Ben is chosen at the top", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start({ share: true });
  await phone.step(2);
  await page.getByTestId("switcher").click();
  await page.getByTestId("person-ben").click();
  await expect(page.getByTestId("whose")).toContainText("Ada");
  await phone.step(2);
  await page.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.of("ben")).toHaveLength(0);
  expect(mock.of("ada")[0].page.points).toBe(4);
  expect([...mock.saves(), ...mock.updates()].every((c) => c.as === "ada" && c.path.startsWith("/api/athletes/ada/"))).toBe(true);
  expect(mock.violations).toEqual([]);
});

test("two tabs: one records, the other says so and has nothing to press; when the first is killed, it takes over", async ({ phone, mock }) => {
  await phone.open();
  await phone.start();
  await phone.step(2);
  const other = await phone.context.newPage();
  await other.goto(mock.origin);
  await expect(other.getByTestId("recorder")).toHaveAttribute("data-state", "elsewhere");
  for (const button of ["start", "pause", "resume", "finish"]) await expect(other.getByTestId(button)).toHaveCount(0);
  const activity = (await phone.journal()).recordings[0].activityId;
  await phone.kill();
  await expect(other.getByTestId("recorder")).toHaveAttribute("data-state", "RECORDING");
  phone.page = other;
  await phone.step(2);
  await other.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").map((k) => k.page.activityId)).toEqual([activity]);
});

test("refused: the reason, nothing more is sent, the copy stays and can be had as a file; the next ride saves", async ({ phone, mock }) => {
  const page = await phone.open();
  mock.instead = ({ method, path }) => (method === "PUT" && path.includes("/points/") ? { status: 400, code: "invalid-request", more: { errors: [{ field: "points.at[0]", message: "is more than 10 minutes ahead" }] } } : undefined);
  await phone.start();
  await phone.step(2);
  await page.getByTestId("finish").click();
  const { activityId } = (await phone.journal()).recordings[0];
  const item = page.getByTestId(`on-this-phone-${activityId}`);
  await expect(item).toHaveAttribute("data-status", "refused");
  await expect(item.getByTestId("refusal")).toContainText("Something in the request is not right.");
  await expect(item.getByTestId("refusal")).toContainText("is more than 10 minutes ahead");
  mock.instead = null;
  const asked = mock.saves().length;
  await page.reload();
  await expect(item).toHaveAttribute("data-status", "refused");
  const [download] = await Promise.all([page.waitForEvent("download"), item.getByTestId("save-as-file").click()]);
  expect(download.suggestedFilename()).toBe(`fellmark-${activityId}.json`);
  const file = JSON.parse(readFileSync(await download.path(), "utf8"));
  expect(Object.keys(file)).toEqual(["activityId", "athleteId", "type", "states", "points"]);
  expect(file.points.lat).toHaveLength(2);
  expect(file.states.map((s: { state: string }) => s.state)).toEqual(["STARTED", "COMPLETE"]);
  await phone.start();
  await phone.step(1);
  await page.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.saves().slice(asked).some((c) => c.path.includes(activityId))).toBe(false);
  expect((await phone.journal()).recordings.map((r) => [r.activityId, r.status])).toEqual([[activityId, "refused"]]);
});

test("a hotel's network answers everything with a page of its own: the copy stays until Fellmark itself has answered", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start();
  await phone.step(2);
  mock.instead = () => ({ page: "<h1>Welcome to the hotel</h1>" });
  await page.getByTestId("finish").click();
  await expect(page.getByText("On this phone, waiting for signal.")).toBeVisible();
  expect((await phone.journal()).recordings).toHaveLength(1);
  mock.instead = null;
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.of("ada")[0].page.points).toBe(2);
});

test("live-service is away: the athlete reads it, and the ride is saved", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start({ share: true });
  await phone.step(2);
  await expect(page.getByTestId("friends-cant-see-you")).toHaveCount(0);
  mock.down.live = true;
  await phone.step(2);
  await expect(page.getByTestId("friends-cant-see-you")).toContainText("Friends can't see you right now");
  mock.down.live = false;
  await phone.step(1);
  await expect(page.getByTestId("friends-cant-see-you")).toHaveCount(0);
  const seqs = mock.updates().filter((c) => c.status === 204).flatMap((c) => c.body.points.seq);
  expect(seqs).toEqual([0, 1, 2, 3, 4]);
  mock.down.live = true;
  await page.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").length).toBe(1);
});

test("the simulated way needs no position, and goes on where it was after the tab was killed", async ({ phone, mock }) => {
  await phone.context.clearPermissions();
  await phone.open();
  await phone.page.getByTestId("simulate").check();
  await phone.start();
  await expect.poll(async () => Number(await phone.page.getByTestId("distance").getAttribute("data-value")), { timeout: 20_000 }).toBeGreaterThan(80);
  await phone.kill();
  await phone.page.goto(mock.origin);
  await expect(phone.recorder).toHaveAttribute("data-state", "RECORDING");
  await expect.poll(async () => Number(await phone.page.getByTestId("distance").getAttribute("data-value")), { timeout: 20_000 }).toBeGreaterThan(110);
  await phone.page.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").length).toBe(1);
  const { route, page } = mock.of("ada")[0];
  // No jump: never faster than 8 m/s between two points.
  expect(page.distanceMeters).toBeLessThanOrEqual(Math.ceil(((route.at.at(-1)! - route.at[0]) / 1000) * 8) + 2);
});

test("not allowed to see the position: it says so and goes on", async ({ phone }) => {
  await phone.context.clearPermissions();
  await phone.open();
  await phone.start();
  await expect(phone.page.getByTestId("no-position")).toContainText("may not see where you are");
  await phone.context.grantPermissions(["geolocation"]);
  await phone.step(2);
  await expect(phone.page.getByTestId("no-position")).toHaveCount(0);
  await expect(phone.page.getByTestId("route-so-far")).not.toHaveAttribute("data-points", "0");
});

test("the phone's clock is set back during a ride: time stands still and it says so", async ({ phone }) => {
  await phone.open();
  await phone.start();
  await phone.step(2);
  await phone.page.evaluate(() => {
    const real = Date.now;
    Date.now = () => real() - 3_600_000;
  });
  await expect(phone.page.getByTestId("clock-back")).toBeVisible();
  const moving = Number(await phone.page.getByTestId("moving-time").getAttribute("data-value"));
  expect(moving).toBeGreaterThanOrEqual(1);
  await phone.page.getByTestId("finish").click();
  await expect(phone.page.getByText("Saved:")).toBeVisible();
});

test("a recording of nearly 50,000 points opens, goes on and ends by itself when it is full", async ({ phone, mock }) => {
  await phone.open("/feed");
  const n = 49_997;
  const start = Date.now() - n * 1000 - 60_000;
  await phone.page.evaluate(async ({ n, start }) => {
    const activityId = `${start.toString(16).padStart(12, "0").replace(/^(.{8})/, "$1-")}-7000-8000-000000000001`;
    const db = await new Promise<IDBDatabase>((ok) => {
      const open = indexedDB.open("fellmark", 1);
      open.onsuccess = () => ok(open.result);
    });
    const tx = db.transaction(["recordings", "entries"], "readwrite");
    tx.objectStore("recordings").add({ activityId, athleteId: "ada", type: "RIDE", share: false, status: "recording", refusal: null });
    for (let from = 0; from < n; from += 500) {
      const i = Array.from({ length: Math.min(500, n - from) }, (_, k) => from + k);
      tx.objectStore("entries").add({ activityId, states: from ? [] : [{ state: "STARTED", at: new Date(start).toISOString() }], points: { lat: i.map((k) => Math.round((54.6 + Math.sin(k / 900) / 10) * 1e6) / 1e6), lon: i.map((k) => Math.round((-3.1 + Math.cos(k / 700) / 10) * 1e6) / 1e6), at: i.map((k) => start + k * 1000) } });
    }
    await new Promise((ok) => (tx.oncomplete = ok));
    db.close();
  }, { n, start });
  await phone.page.goto(mock.origin);
  await expect(phone.recorder).toHaveAttribute("data-state", "RECORDING");
  await expect(phone.page.getByTestId("route-so-far")).toHaveAttribute("data-points", String(n));
  await phone.step(3);
  await expect(phone.page.getByTestId("was-full")).toBeVisible();
  await expect.poll(() => mock.of("ada").length, { timeout: 30_000 }).toBe(1);
  expect(mock.saves()).toHaveLength(51);
  await phone.page.getByRole("link", { name: "Look at it" }).click();
  await expect(phone.page.getByTestId("route")).toHaveAttribute("data-points", "50000");
});

test("the site's data is cleared during a ride: all of it is written down again, and saved", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start();
  await phone.step(3);
  const cdp = await phone.context.newCDPSession(page);
  await cdp.send("Storage.clearDataForOrigin", { origin: mock.origin, storageTypes: "indexeddb" });
  await phone.step(2);
  await page.getByTestId("pause").click();
  await expect.poll(async () => (await phone.journal()).entries.flatMap((e) => e.points.at).length).toBe(5);
  await cdp.send("Storage.clearDataForOrigin", { origin: mock.origin, storageTypes: "indexeddb" });
  await page.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.of("ada")[0].page.points).toBe(5);
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  await expect.poll(phone.journal).toEqual({ recordings: [], entries: [] });
});

/** From now on nothing can be written, as when the storage is full. */
const full = () => {
  const real = IDBDatabase.prototype.transaction;
  IDBDatabase.prototype.transaction = function (stores, mode, options) {
    if (mode === "readwrite") throw new DOMException("full", "QuotaExceededError");
    return real.call(this, stores, mode, options);
  };
};

test("the storage is full: the athlete reads that the ride isn't safe, and gets it as a file or saved", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start();
  await phone.step(1);
  await page.evaluate(full);
  await phone.step(1);
  await page.getByTestId("pause").click();
  await expect(page.getByTestId("not-written")).toContainText("isn't safe");
  await phone.context.setOffline(true);
  await page.getByTestId("finish").click();
  const item = page.locator("[data-testid^=on-this-phone-]");
  await expect(item).toContainText("Keep this page open");
  const [download] = await Promise.all([page.waitForEvent("download"), item.getByTestId("save-as-file").click()]);
  expect(JSON.parse(readFileSync(await download.path(), "utf8")).points.at).toHaveLength(2);
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  await phone.context.setOffline(false);
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.of("ada")[0].page.points).toBe(2);
  await expect(item).toHaveCount(0);
});

test("the receiver says nothing at all: the athlete reads it", async ({ phone }) => {
  await phone.page.addInitScript(() => {
    Geolocation.prototype.watchPosition = () => 1;
  });
  await phone.open();
  await phone.start();
  await expect(phone.page.getByTestId("no-position")).toContainText("No position right now", { timeout: 20_000 });
});

test("the journal can't be read at first: it says so, and opens by itself", async ({ phone, mock }) => {
  await phone.page.addInitScript(() => {
    const real = IDBFactory.prototype.open;
    let failing = 1;
    IDBFactory.prototype.open = function (...args) {
      if (failing-- > 0) throw new DOMException("Internal error.", "UnknownError");
      return real.apply(this, args);
    };
  });
  await phone.open();
  await expect(phone.page.getByTestId("no-journal")).toContainText("tries again");
  await expect(phone.page.getByTestId("no-journal")).not.toContainText("private window");
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  expect(mock.violations).toEqual([]);
});

test("the demo is switched off during a ride: the ride keeps its screen", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.start();
  await phone.step(1);
  mock.demo = false;
  await page.reload();
  await expect.poll(() => mock.calls.filter((c) => c.path === "/api/meta" && c.answer?.demo === false).length).toBeGreaterThan(0);
  await expect(page.getByTestId("switcher")).toHaveCount(0); // the answer is on the screen
  await page.getByTestId("pause").click();
  await expect(phone.recorder).toHaveAttribute("data-state", "PAUSED");
  await page.getByTestId("finish").click();
  await expect(page.getByTestId("switcher-off")).toBeVisible();
});

test("finished without a signal, and the tab killed: friends hear of the end once the next page has saved it", async ({ phone, mock }) => {
  await phone.open();
  await phone.ready();
  await phone.start({ share: true });
  await phone.step(2);
  await expect.poll(() => mock.live.sessions.get("ada")?.points.length).toBe(2);
  await phone.context.setOffline(true);
  await phone.page.getByTestId("finish").click();
  await expect(phone.page.getByText("On this phone, waiting for signal.")).toBeVisible();
  await phone.kill();
  await phone.page.goto(mock.origin);
  expect(mock.live.sessions.get("ada")!.state).toBe("RECORDING");
  await phone.context.setOffline(false);
  await expect.poll(() => mock.live.sessions.get("ada")!.state).toBe("FINISHED");
  expect(mock.of("ada")).toHaveLength(1);
  expect(mock.updates().filter((c) => c.body.state === "FINISHED").map((c) => c.as)).toEqual(["ada"]);
  await expect.poll(phone.journal).toEqual({ recordings: [], entries: [] });
});
