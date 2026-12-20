import { madeUp } from "../support/api";
import { expect, test } from "../support/fixtures";
import { columns, outlineOf } from "../support/geo";
import { lost } from "../support/rider";
import { TEXT } from "../support/screen";
import { isArchived, isRunning, shardsWithMonth, stored } from "../support/stack";
import { by, left } from "../support/wait";

// ACCEPTANCE.md J7. The phone from the drawer. Triggered from outside.

/** An hour of the same day five months back, or of that month's last day. */
function fiveMonthsAgo(hour: number, now = new Date()) {
  const [year, month] = [now.getUTCFullYear(), now.getUTCMonth() - 5];
  const days = new Date(Date.UTC(year, month + 1, 0)).getUTCDate();
  return Date.UTC(year, month, Math.min(now.getUTCDate(), days), hour);
}

test("J7 the phone from the drawer", async ({ journey }) => {
  test.setTimeout(8 * 60_000);
  const { ada } = journey;
  // Its month is that of the start. Two more that must come through it: one in the same partition, one from today.
  const ride = madeUp({ count: 300, end: fiveMonthsAgo(9) });
  const others = { "another of that month": madeUp({ count: 150, end: fiveMonthsAgo(12) }), "a recent one": madeUp({ count: 100 }) };
  const { "another of that month": second, "a recent one": recent } = others;
  const month = ride.states[0].at.slice(0, 7);
  expect(second.states[0].at.slice(0, 7), "setup").toBe(month);
  const address = `/activities/ada/${ride.id}`;
  const outline = outlineOf(ride.points).map(({ lat, lon }) => ({ lat, lon }));
  expect(outline.length, "setup: the route is longer than its outline").toBe(64);
  const [screen, phone] = [await journey.device("ada", { phone: false }), await journey.device("ada")];
  const away = screen.app.by("route-unavailable");
  /** All three, point by point. */
  const allRoutes = async (when: string) => {
    for (const [what, sent] of Object.entries({ "the ride": ride, ...others }))
      expect(await ada.route("ada", sent.id).catch((e) => e.message), `${when}: the route of ${what}, as it was sent`).toEqual(sent.points);
  };
  /** The next route that the page is given. */
  const pagesRoute = () => screen.page.waitForResponse((r) => new URL(r.url()).pathname.endsWith(`${ride.id}/route`) && r.ok(), { timeout: 60_000 }).then(async (r) => (await r.json()).points, (e) => e.message);
  let figures = { distanceMeters: 0, movingSeconds: 0 };

  await test.step("1. a ride from five months ago is archived", async () => {
    await ada.save(recent);
    await ada.save(second);
    figures = await ada.save(ride);
    const at = Date.now();
    await by(at + 120_000, `both routes are in storage, and no shard has the partition of ${month}`, async () => {
      const keys = await stored(`${month}/ada/`);
      return [ride, second].every((r) => keys.includes(`${month}/ada/${r.id}`)) && (await shardsWithMonth(month)).length === 0 && (await isArchived("ada", ride.id)) && (await isArchived("ada", second.id));
    }, 1000);
    console.log(`  archived after ${((Date.now() - at) / 1000).toFixed(0)} s`);
    await allRoutes("archived");
    const given = pagesRoute();
    await screen.app.open(address);
    expect(await given, "the page has the points that were sent").toEqual(columns(ride.points));
    await screen.app.expectFullRoute(300, Date.now() + 10_000);
    await expect(await screen.app.behindTheScenes()).toContainText(TEXT.fromArchive);
    await expect(away, "nothing is said to be away").toHaveCount(0);
    const facts = (await ada.json("GET", `/api/athletes/ada/activities/${recent.id}/route`)).facts.map((f: any) => f.key);
    expect(facts, "the recent one isn't said to be archived").toEqual(["route-from-postgres"]);
  });

  await test.step("2. storage is killed", async () => {
    await journey.kill("rustfs");
    const opened = Date.now();
    await screen.app.open(address);
    await expect(screen.app.by("route")).toHaveAttribute("data-kind", "outline", { timeout: left(opened + 10_000) });
    await expect(screen.app.by("route"), "the outline that is drawn").toHaveAttribute("data-points", "64", { timeout: left(opened + 10_000) });
    await expect(away).toBeVisible({ timeout: left(opened + 10_000) });
    await expect(away).toContainText(TEXT.routeAway);
    expect(await screen.app.figure("activity-distance")).toBe(figures.distanceMeters);
    expect(await screen.app.figure("activity-moving")).toBe(figures.movingSeconds);
    expect(Date.now() - opened, "all of it within 10 s").toBeLessThanOrEqual(10_000);
    const { lat, lon } = (await ada.activity("ada", ride.id)).outline;
    expect(lat.map((l, i) => ({ lat: l, lon: lon[i] })), "the outline is the 64 points that contracts/recording.md names").toEqual(outline);
    expect(await ada.route("ada", recent.id), "a recent route needs no storage").toEqual(recent.points);
    console.log(`  figures, outline and the notice after ${((Date.now() - opened) / 1000).toFixed(1)} s`);

    const id = await phone.start({ type: "RIDE" });
    await phone.rider.ride(10);
    await phone.press("finish");
    await journey.saved(phone, id, phone.rider.presses.at(-1)!.from + 10_000);
    expect(lost(await ada.route("ada", id), phone.rider.recorded)).toBeNull();
    expect(await isRunning("rustfs"), "storage was away all the while").toBe(false);
  });

  await test.step("3. storage is back", async () => {
    await screen.page.evaluate(() => void ((window as any).__sameLoad = true));
    const given = pagesRoute();
    const started = await journey.start("rustfs");
    await screen.app.expectFullRoute(300, started + 30_000);
    await expect(away).toHaveCount(0);
    expect(await given, "the page has the points that were sent, again").toEqual(columns(ride.points));
    console.log(`  the full route is back ${((Date.now() - started) / 1000).toFixed(1)} s after storage's start`);
    expect(await screen.page.evaluate(() => (window as any).__sameLoad), "without a reload").toBe(true);
    await allRoutes("at the end");
  });
});
