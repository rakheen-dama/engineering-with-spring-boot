import { expect, test } from "../support/fixtures";
import { everyServiceIsReady } from "../support/api";
import { Follower } from "../support/live";
import { lost } from "../support/rider";
import { by, within } from "../support/wait";
import { execFile } from "node:child_process";
import { fileURLToPath } from "node:url";

// `run.sh down` and `run.sh up` in the middle of a ride: the phone records on, friends find it again, and everything from before is still there.

const run = (...args: string[]) => new Promise<void>((ok, no) => execFile(fileURLToPath(new URL("../../run.sh", import.meta.url)), args, { timeout: 8 * 60_000 }, (e, _, err) => (e ? no(new Error(`run.sh ${args[0]}: ${err.slice(-500)}`)) : ok())));

test("down and up in the middle of a ride", async ({ journey }) => {
  const { ada, ben, cleo } = journey;
  await journey.booksAreRight();
  const feed = (await ben.feed()).map((a) => a.activityId);
  const phone = await journey.device("ada");
  const id = await phone.start({ type: "RIDE", share: true });
  const stop = phone.rider.keepRiding();
  let follower: Follower | undefined;
  try {
    await by(Date.now() + 10_000, "Ben can follow", async () => (await ben.follow("ada")).status === 200);
    const down = Date.now();
    await run("down");
    await expect(phone.app.by("friends-cant-see-you")).toBeVisible();
    await run("up", "--no-build");
    console.log(`  down and up took ${((Date.now() - down) / 1000).toFixed(0)} s`);
    await within(60, "every service is ready", everyServiceIsReady);
    await journey.lookAgain();
    follower = new Follower(cleo, "ada", 1000);
    await within(30, "Ben can follow again: live-service has its copy of the friendships from Kafka's volume", async () => (await ben.follow("ada")).status === 200);
    await expect(phone.app.by("friends-cant-see-you")).toBeHidden();
    expect((await ben.feed()).map((a) => a.activityId), "the feed is as it was").toEqual(feed);
    await journey.boardsAreRight(Date.now() + 15_000);
  } finally {
    await stop();
    await follower?.end();
  }
  expect(follower!.answers.filter((a) => a.status === 200), "Cleo never could").toEqual([]);
  await phone.press("finish");
  await journey.saved(phone, id, phone.rider.presses.at(-1)!.from + 10_000);
  expect(lost(await ada.route("ada", id), phone.rider.recorded), "no point is lost, however long it took").toBeNull();
});
