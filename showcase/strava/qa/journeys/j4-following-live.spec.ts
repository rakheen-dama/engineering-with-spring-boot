import { expect, test } from "../support/fixtures";
import { alongside, Follower, hangs, longestStill, movedAfter, movesOf, notOnce, notYet, Polls } from "../support/live";
import { lost } from "../support/rider";
import { TEXT } from "../support/screen";
import { by, left, named, within } from "../support/wait";

// ACCEPTANCE.md J4. Following live.

test("J4 following live", async ({ journey }) => {
  const { ada, ben, cleo } = journey;
  const [phone, his] = [await journey.device("ada"), await journey.device("ben")];
  const { rider } = phone;
  const polls = Polls.of(his.page, "ada");
  const stranger = new Follower(cleo, "ada");
  let id = "";
  let stop = async () => {};
  const marker = async () => alongside(await movesOf(his.page), rider.recorded);

  try {
    const opened = await test.step("1. Ben opens follow within 5 s and watches for 60 s", async () => {
      id = await phone.start({ type: "RIDE", share: true });
      const started = rider.presses[0].from;
      stop = rider.keepRiding();
      const opened = Date.now();
      await his.app.open("/follow/ada");
      expect(opened - started, "setup: within 5 s").toBeLessThan(5000);
      const moved = await by(opened + 15_000, "the marker moves", async () => movedAfter(await marker(), opened), 200);
      const noSignal = his.app.page.getByText(TEXT.noSignal);
      await expect(his.app.followState(), "there is a signal").toHaveAttribute("data-state", "RECORDING");
      await expect(noSignal, "and the page doesn't say otherwise").toBeHidden();
      await named(opened + 60_000);
      const still = longestStill(await marker(), moved, opened + 60_000);
      console.log(`  moved after ${((moved - opened) / 1000).toFixed(1)} s; then never still for more than ${still.ms} ms`);
      expect(still.ms, `the longest it stood still, ${((still.at - opened) / 1000).toFixed(1)} s after opening; the page drew no frame for: ${JSON.stringify(await hangs(his.page))}`).toBeLessThanOrEqual(1000);
      const answers = await polls.settled();
      expect(notOnce(answers, id), "every seq is in exactly one answer").toBeNull();
      const old = rider.recorded.filter((f) => f.at < Date.now() - 6000);
      expect(notYet(old, answers), "and what was recorded more than 6 s ago has come").toEqual([]);
      return opened;
    });

    await test.step("2. Ada has no network for 30 s", async () => {
      const cut = Date.now();
      await phone.context.setOffline(true);
      await expect(his.app.followState()).toHaveAttribute("data-state", "no-signal", { timeout: left(cut + 15_000) });
      await expect(his.app.page.getByText(TEXT.noSignal).first()).toBeVisible({ timeout: left(cut + 15_000) });
      await named(cut + 30_000);
      const back = Date.now();
      const stood = longestStill(await marker(), cut, back);
      expect(stood.ms, "setup: it had stood still, so moving again means something").toBeGreaterThan(5000);
      await phone.context.setOffline(false);
      const hole = rider.recorded.filter((f) => f.at > cut && f.at < back);
      expect(hole.length, "setup: positions during the hole").toBeGreaterThanOrEqual(14);
      const moved = await by(back + 15_000, "the marker moves again", async () => movedAfter(await marker(), back), 200);
      console.log(`  moves again ${((moved - back) / 1000).toFixed(1)} s after the network is back`);
      await by(back + 15_000, "the points of the hole arrive", async () => notYet(hole, await polls.settled()).length === 0);
      expect(notOnce(await polls.settled(), id), "still every seq in exactly one answer").toBeNull();
      await expect(his.app.followState()).toHaveAttribute("data-state", "RECORDING");
      await expect(his.app.page.getByText(TEXT.noSignal), "the notice is gone").toBeHidden();
    });

    await test.step("3. Ada withdraws the friendship", async () => {
      expect((await ben.follow("ada")).status, "setup: until now he could").toBe(200);
      journey.afterwards(async () => {
        await ada.befriend("ben");
        expect(await ben.stands("ada"), "friends again").toBe("friends");
      });
      await phone.app.go("/friends");
      const withdraw = phone.app.by("withdraw-ben");
      await expect(withdraw).toBeVisible();
      const withdrawn = Date.now();
      await withdraw.click();
      await by(withdrawn + 5000, "Ben's page is answered 404", async () => (await polls.settled()).some((a) => a.at > withdrawn && a.status === 404 && a.code === "not-live"), 100);
      expect(await ben.follow("ada")).toMatchObject({ status: 404, body: { code: "not-live" } });
      await named(withdrawn + 12_000);
      const later = (await polls.settled()).filter((a) => a.at > withdrawn + 5000);
      expect(later.filter((a) => a.status !== 404), "and nothing else from then on").toEqual([]);
      expect(await phone.app.page.evaluate(() => navigator.onLine)).toBe(true);
    });

    await test.step("3. Cleo's polls have answered 404 all along", async () => {
      const answers = await stranger.end();
      expect(answers.filter((a) => a.status !== 404 || a.code !== "not-live")).toEqual([]);
      const meanwhile = (await polls.settled()).filter((a) => a.status === 200).map((a) => a.at);
      expect(answers.filter((a) => a.at > opened && a.at < meanwhile.at(-1)!).length, "she asked while Ben could follow").toBeGreaterThan(20);
    });
  } finally {
    await stranger.end();
    await stop();
  }
  await phone.app.go("/");
  await phone.press("finish");
  await within(15, "the ride is saved", async () => (await ada.call("GET", `/api/athletes/ada/activities/${id}`)).status === 200);
  expect(lost(await ada.route("ada", id), rider.recorded), "with the half minute that had no signal").toBeNull();
});
