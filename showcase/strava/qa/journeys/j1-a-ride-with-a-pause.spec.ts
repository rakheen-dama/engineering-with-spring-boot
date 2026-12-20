import { Athlete } from "../support/api";
import { place } from "../support/boards";
import { expect, test } from "../support/fixtures";
import { figures } from "../support/geo";
import { lost } from "../support/rider";
import { by, left, named } from "../support/wait";

// ACCEPTANCE.md J1. A ride with a pause.

const near = (is: number, should: number, by: number, what: string) => expect(Math.abs(is - should), `${what}: ${is}, should be ${should} ±${by}`).toBeLessThanOrEqual(by);

test("J1 a ride with a pause", async ({ journey }) => {
  const { ada, ben, cleo } = journey;
  await journey.booksAreRight();
  const boards = (["world", "GB"] as const).map((region) => ({ type: "RIDE", region, window: "all-time" }) as const);
  const before = await Promise.all(boards.map((b) => place(ada, b)));
  const [phone, his, hers] = [await journey.device("ada"), await journey.device("ben"), await journey.device("cleo")];
  const { rider } = phone;
  let id = "";
  let finished = 0;

  const ride = await test.step("1. ride 40 s, pause 20 s while moving 500 m, ride 20 s, finish", async () => {
    id = await phone.start({ type: "RIDE" });
    await rider.ride(40);
    await phone.press("pause");
    await rider.move(20, 500);
    await phone.press("resume");
    await rider.ride(20);
    const shown = { metres: await phone.app.figure("distance"), seconds: await phone.app.figure("moving-time") };
    await phone.press("finish");
    finished = rider.presses.at(-1)!.from;
    const saved = await journey.saved(phone, id, finished + 10_000);

    near(saved.movingSeconds, 60, 2, "moving time");
    near(saved.elapsedSeconds, 80, 2, "elapsed");
    expect(rider.metres, "the course: 19 and 9 steps of 16 m").toBeGreaterThan(440);
    near(saved.distanceMeters, rider.metres, rider.metres / 100, "distance");
    // Read right after the last position, which the page may not have drawn yet: one step of 16 m less is fine, the 500 m aren't.
    near(shown.metres, rider.metres - 8, 8 + rider.metres / 100, "distance on the phone just before finishing");
    near(shown.seconds, 60, 3, "moving time on the phone just before finishing");
    const route = await ada.route("ada", id);
    expect(lost(route, rider.recorded), "the route against what was given while recording").toBeNull();
    expect(figures(route, saved.states!), "the figures are those of the saved route and buttons").toEqual({ distanceMeters: saved.distanceMeters, movingSeconds: saved.movingSeconds, elapsedSeconds: saved.elapsedSeconds });
    return saved;
  });

  await test.step("2. Ben sees it in the feed, Cleo gets 404, Ada's metres have risen", async () => {
    const opened = Date.now();
    await his.app.go("/feed");
    await expect(his.app.inFeed(id)).toBeVisible({ timeout: left(opened + 10_000) });
    const same = { activityId: id, distanceMeters: ride.distanceMeters, movingSeconds: ride.movingSeconds, elapsedSeconds: ride.elapsedSeconds };
    expect((await ben.feed()).find((a) => a.activityId === id)).toMatchObject(same);
    await his.app.open(`/activities/ada/${id}`);
    await expect.poll(() => his.app.figure("activity-distance"), { message: "the same distance on Ben's page" }).toBe(ride.distanceMeters);
    expect(await his.app.figure("activity-moving")).toBe(ride.movingSeconds);

    // The address as Cleo: what her own page is answered, and that it shows nothing of the ride.
    const answer = hers.page.waitForResponse((r) => new URL(r.url()).pathname === Athlete.path("ada", id) && r.request().method() === "GET");
    await hers.app.open(`/activities/ada/${id}`);
    expect((await answer).status()).toBe(404);
    await expect(hers.app.by("route")).toHaveCount(0);
    for (const path of ["", "/route"]) expect(await cleo.call("GET", Athlete.path("ada", id) + path)).toMatchObject({ status: 404, body: { code: "not-found" } });

    const risen = async () => (await Promise.all(boards.map((b) => place(ada, b)))).map((now, i) => now - before[i]);
    await by(finished + 15_000, `Ada's metres have risen by ${ride.distanceMeters}, world and GB`, async () => (await risen()).every((r) => r === ride.distanceMeters));
    await named(finished + 20_000); // an event that comes twice comes late
    expect(await risen(), "and not more").toEqual([ride.distanceMeters, ride.distanceMeters]);
  });
});
