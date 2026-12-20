import { boardsOf, fromActivities, place } from "../support/boards";
import { expect, test } from "../support/fixtures";
import { lost } from "../support/rider";
import { waitingEvents } from "../support/stack";
import { by, left, named } from "../support/wait";

// ACCEPTANCE.md J6. Kafka is away; corrections. Triggered from outside.

test("J6 Kafka is away; corrections", async ({ journey }) => {
  test.setTimeout(8 * 60_000);
  const { ada } = journey;
  const board = { type: "RUN", region: "world", window: "all-time" } as const;
  const boards = boardsOf(["world", "GB"]);
  await journey.booksAreRight();
  const before = await place(ada, board);
  const [phone, his] = [await journey.device("ada"), await journey.device("ben")];
  let id = "";
  let metres = 0;

  await test.step("1. Kafka is killed, and a run is saved", async () => {
    await journey.kill("kafka");
    id = await phone.start({ type: "RUN" });
    await phone.rider.ride(10, 3);
    await phone.press("finish");
    const finished = phone.rider.presses.at(-1)!.from;
    const saved = await journey.saved(phone, id, finished + 10_000);
    const at = Date.now();
    metres = saved.distanceMeters;
    expect(metres, "setup: a run that a board would show").toBeGreaterThan(0);
    expect(lost(await ada.route("ada", id), phone.rider.recorded)).toBeNull();
    await his.app.go("/feed");
    await expect(his.app.inFeed(id)).toBeVisible({ timeout: left(at + 10_000) });
    await named(at + 10_000);
    expect(await place(ada, board), "10 s later the board still doesn't have it").toBe(before);
    expect(await waitingEvents(), "its event waits in the outbox").toBeGreaterThan(0);
  });

  await test.step("2. Kafka is back", async () => {
    const started = await journey.start("kafka");
    await by(started + 60_000, "the board has it", async () => (await place(ada, board)) !== before);
    console.log(`  counted ${((Date.now() - started) / 1000).toFixed(1)} s after Kafka's start`);
    expect((await place(ada, board)) - before, "counted once").toBe(metres);
    await named(Date.now() + 10_000); // a send that was given up and repeated comes twice, the second time late
    expect((await place(ada, board)) - before, "still once").toBe(metres);
    await journey.boardsAreRight(Date.now() + 6000, boards);
  });

  await test.step("3. it becomes a ride, and is then deleted", async () => {
    await phone.app.open(`/activities/ada/${id}`);
    for (const { what, press, is } of [
      { what: "a ride now", press: () => phone.app.by("change-type").click(), is: async () => (await ada.activity("ada", id)).type === "RIDE" },
      { what: "deleted", press: () => phone.app.delete(), is: async () => (await ada.call("GET", `/api/athletes/ada/activities/${id}`)).status === 404 },
    ]) {
      const at = Date.now();
      await press();
      await by(at + 15_000, what, is);
      await journey.boardsAreRight(at + 15_000, boards, fromActivities);
      console.log(`  ${what}, and all ${boards.length} boards are right, after ${((Date.now() - at) / 1000).toFixed(1)} s`);
      const now = await fromActivities();
      expect(now.find((e) => e.athlete === "ada" && e.activity === id)?.type ?? "gone", "Postgres has the change itself").toBe(what === "deleted" ? "gone" : "RIDE");
    }
    expect(await place(ada, board), "as before").toBe(before);
  });
});
