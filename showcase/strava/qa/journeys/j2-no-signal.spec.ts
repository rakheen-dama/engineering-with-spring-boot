import { expect, test } from "../support/fixtures";
import type { Point } from "../support/geo";
import { isEmpty, written } from "../support/journal";
import { compare, lost, lostInCrash } from "../support/rider";
import { TEXT } from "../support/screen";

// ACCEPTANCE.md J2. No signal, and the phone dies.

test("J2 no signal, and the phone dies", async ({ journey }) => {
  const { ada } = journey;
  const phone = await journey.device("ada");
  const { rider } = phone;
  let id = "";
  let killed = 0;
  let given: typeof rider.recorded = [];
  let reopened: ReturnType<typeof written>;
  /** A copy that should have all of the ride: what was found after the crash as it was found, and all that was given since. */
  const wholeRide = (points: Point[]) => {
    const since = rider.recorded.slice(given.length);
    const [before, after] = [points.slice(0, points.length - since.length), points.slice(points.length - since.length)];
    expect(before, "what was found in the journal after the crash is still there").toEqual(reopened.points);
    expect(lostInCrash(before, given, killed), "what was given before the crash").toBeNull();
    expect(lost(after, since), "of what was given after the crash nothing is missing").toBeNull();
  };

  await test.step("1. 20 s online, 40 s offline, the tab dies, the page is opened again", async () => {
    id = await phone.start({ type: "RIDE" });
    await rider.ride(20);
    await phone.context.setOffline(true);
    await rider.ride(40);
    killed = await phone.killTab();
    given = [...rider.recorded];
    expect(given.length, "20 s and 40 s of positions").toBe(30);

    await phone.openAgain();
    await phone.app.expectState("RECORDING");
    const journal = await phone.journal();
    expect(journal.recordings, "the ride is there").toMatchObject([{ activityId: id, athleteId: "ada", type: "RIDE", status: "recording" }]);
    reopened = written(journal, id);
    const { points, states } = reopened;
    expect(lostInCrash(points, given, killed)).toBeNull();
    expect(states.map((s) => s.state), "the button that was pressed").toEqual(["STARTED"]);
    console.log(`  ${compare(points, given).missing.length} of ${given.length} positions were lost with the tab`);
    expect(await phone.page.evaluate(() => navigator.onLine), "still offline").toBe(false);
  });

  let had: ReturnType<typeof written>;
  await test.step("2. 20 s more, and finish", async () => {
    await rider.ride(20);
    const waiting = phone.app.onThisPhone(id);
    await expect(waiting, "it doesn't wait while it is going on").toHaveCount(0);
    await phone.press("finish");
    await expect(waiting).toBeVisible();
    await expect(waiting).toContainText(TEXT.waiting);
    await expect(waiting).toHaveAttribute("data-status", "waiting");
    had = written(await phone.journal(), id);
    wholeRide(had.points);
    expect(had.states.map((s) => s.state)).toEqual(["STARTED", "COMPLETE"]);
    for (const [i, { button, from, to }] of rider.presses.entries()) {
      const at = Date.parse(had.states[i].at);
      expect(at >= from - 50 && at <= to + 50, `${button} is written down with the time it was pressed`).toBe(true);
    }
    expect((await ada.call("GET", `/api/athletes/ada/activities/${id}`)).status, "the server has nothing yet").toBe(404);
  });

  await test.step("3. online again", async () => {
    const online = Date.now();
    await phone.context.setOffline(false);
    const saved = await journey.saved(phone, id, online + 10_000);
    const route = await ada.route("ada", id);
    expect(route, "exactly the points the phone had").toEqual(had.points);
    wholeRide(route);
    expect(saved.points).toBe(had.points.length);
    expect(saved.states).toEqual(had.states);
    expect(isEmpty(await phone.journal())).toBe(true);
  });
});
