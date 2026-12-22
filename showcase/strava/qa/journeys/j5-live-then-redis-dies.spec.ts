import { Athlete, ready } from "../support/api";
import { ask, boardsOf, fromActivities, fromEfforts, goneAgain, nameOf, Watch, wrongNow } from "../support/boards";
import { expect, test } from "../support/fixtures";
import { Follower } from "../support/live";
import { lost } from "../support/rider";
import { TEXT } from "../support/screen";
import { by, left, named, within } from "../support/wait";

// ACCEPTANCE.md J5. live-service, then Redis, dies. Triggered from outside.

test("J5 live-service, then Redis, dies", async ({ journey }) => {
  test.setTimeout(10 * 60_000);
  const { ada, ben, dunja } = journey;
  await test.step("before: Ada and Ben are friends, Ada and Dunja are not any more", async () => {
    expect([await ada.stands("ben"), await ada.stands("dunja")]).toEqual(["friends", "friends"]);
    journey.afterwards(async () => {
      await ada.befriend("dunja");
      expect(await dunja.stands("ada"), "friends again").toBe("friends");
    });
    await ada.unfriend("dunja");
  });
  const [phone, his] = [await journey.device("ada"), await journey.device("ben")];
  const { rider } = phone;

  await test.step("1. live-service is killed in the middle of a ride", async () => {
    const id = await phone.start({ type: "RIDE", share: true });
    const stop = rider.keepRiding();
    await his.app.open("/follow/ada");
    await expect(his.app.by("marker"), "setup: Ben sees her").toHaveAttribute("data-lat", /\d/, { timeout: 20_000 });
    await by(Date.now() + 5000, "live-service has heard that Dunja is no friend any more", async () => (await dunja.follow("ada")).status === 404);
    expect((await ben.follow("ada")).status, "setup: Ben can follow").toBe(200);
    await expect(phone.app.by("friends-cant-see-you"), "while they can, it doesn't say that they can't").toBeHidden();
    const given = rider.recorded.length;
    const killed = await journey.kill("live-service");
    await expect(phone.app.by("friends-cant-see-you")).toBeVisible({ timeout: left(killed + 10_000) });
    await expect(phone.app.by("friends-cant-see-you")).toContainText(TEXT.cantSeeYou);
    const shown = await phone.app.figure("distance");
    await named(killed + 20_000);
    await stop();
    expect(rider.recorded.length - given, "setup: rode on").toBeGreaterThanOrEqual(8);
    expect(await phone.app.figure("distance"), "the recording goes on").toBeGreaterThan(shown);
    await phone.app.expectState("RECORDING");
    await phone.press("finish");
    await journey.saved(phone, id, rider.presses.at(-1)!.from + 10_000);
    expect(lost(await ada.route("ada", id), rider.recorded)).toBeNull();
  });

  await test.step("2. live-service is back, and Redis is killed", async () => {
    await journey.start("live-service");
    await within(90, "live-service is ready", () => ready("live-service"));
    await journey.booksAreRight();
    await his.app.open("/boards");
    await expect(his.app.by("board"), "the page has a board").toHaveAttribute("data-state", "there", { timeout: 15_000 });
    await expect(his.app.page.getByText(TEXT.boardsAway), "and doesn't say otherwise").toBeHidden();
    const killed = await journey.kill("redis");
    await Promise.all([
      journey.boardsSay(killed + 10_000, "leaderboards-unavailable"),
      his.app.expectBoardsAway(killed + 10_000),
    ]);
    await his.app.go("/feed");
    await expect(his.app.inFeed((await ben.feed())[0].activityId)).toBeVisible();
    await phone.newRide();
    const id = await phone.start({ type: "RIDE" });
    await phone.rider.ride(10);
    await phone.press("finish");
    await journey.saved(phone, id, phone.rider.presses.at(-1)!.from + 10_000);
    expect(lost(await ada.route("ada", id), phone.rider.recorded)).toBeNull();
    expect((await ben.feed()).map((a) => a.activityId), "the feed works").toContain(id);
  });

  await test.step("3. Redis is back, empty", async () => {
    await phone.newRide();
    const watch = new Watch(ada, boardsOf());
    await watch.begin();
    const started = await journey.start("redis");
    const [bens, dunjas] = [new Follower(ben, "ada", 500), new Follower(dunja, "ada", 500)];
    let stop = async () => {};
    let id = "";
    try {
      id = await phone.start({ type: "RIDE", share: true });
      stop = phone.rider.keepRiding();
      await by(started + 30_000, "Ben can follow the ride that Ada starts now", () => bens.answers.some((a) => a.status === 200 && a.activity === id), 100);
      await expect(phone.app.by("friends-cant-see-you"), "friends can see her again").toBeHidden();
      await named(started + 30_000);
      const late = await Promise.all(boardsOf().map((b) => ask(ada, b)));
      expect(late.filter((a) => a.answer.status !== 200).map((a) => `${nameOf(a.board)} ${a.answer.status}`), "every board is there 30 s after the start").toEqual([]);
      // Also what was saved while Redis was away, which `efforts` may not have had when the boards were made again.
      expect(await wrongNow(ada, boardsOf(), fromActivities), "30 s after the start every board equals the sums of what was saved").toEqual([]);
      watch.answers.push(...late);
    } finally {
      await stop();
      await watch.end();
      await Promise.all([bens.end(), dunjas.end()]);
    }
    const { firstBoard, refused, other } = watch.since(started);
    console.log(`  ${refused.length} times 503; the first board ${((firstBoard!.answered - started) / 1000).toFixed(1)} s after Redis' start; ${watch.answers.length} answers in all`);
    expect(watch.judge(), "from the first 200 on every board equals the sums in Postgres").toEqual([]);
    expect(goneAgain(watch.answers.filter((a) => a.asked >= started)), "from a board's first 200 on it is there").toEqual([]);
    expect(other, "until then 503 and nothing else").toEqual([]);
    expect(refused.length, "setup: it was asked while the boards weren't whole").toBeGreaterThan(0);
    const after = watch.answers.filter((a) => a.asked >= firstBoard!.answered && a.answer.status === 200);
    expect(new Set(after.map((a) => nameOf(a.board))).size, "all 40 were compared").toBe(40);
    expect(await wrongNow(ada, boardsOf(), fromEfforts), "and they are what leaderboard-service itself has").toEqual([]);

    expect(dunjas.answers.filter((a) => a.status === 200), "Dunja never can").toEqual([]);
    expect(dunjas.answers.at(-1), "she isn't told that it is being rebuilt, either").toMatchObject({ status: 404, code: "not-live" });
    await phone.press("finish");
    await within(15, "the ride is saved", async () => (await ada.call("GET", Athlete.path("ada", id))).status === 200);
    expect(lost(await ada.route("ada", id), phone.rider.recorded)).toBeNull();
  });
});
