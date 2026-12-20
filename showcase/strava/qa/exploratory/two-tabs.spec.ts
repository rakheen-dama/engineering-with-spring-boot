import { expect, test } from "../support/fixtures";
import { written } from "../support/journal";
import { lost, lostInCrash } from "../support/rider";
import { Fellmark } from "../support/screen";

// Two tabs on one phone: one records, the other says so and can't; once the first is dead the second takes over, and nothing is doubled.

test("two tabs recording", async ({ journey }) => {
  const { ada } = journey;
  const phone = await journey.device("ada");
  const { rider } = phone;
  const id = await phone.start({ type: "RIDE" });
  await rider.ride(6);

  const second = await phone.context.newPage();
  const other = new Fellmark(second);
  await other.open("/");
  await other.expectState("elsewhere");
  for (const button of ["start", "pause", "resume", "finish"]) await expect(other.by(button), `${button} isn't offered`).toHaveCount(0);
  await rider.ride(10);
  await phone.app.expectState("RECORDING");
  expect((await phone.journal()).recordings, "one recording").toHaveLength(1);

  const before = [...rider.recorded];
  const killed = await phone.killTab();
  [phone.page, phone.app] = [second, other];
  await other.expectState("RECORDING", 15_000);
  const { points } = written(await phone.journal(), id);
  expect(lostInCrash(points, before, killed), "at most what the dead tab hadn't written yet").toBeNull();
  await rider.ride(10);
  await phone.press("finish");
  const had = written(await phone.journal(), id);
  await journey.saved(phone, id, Date.now() + 10_000);
  const route = await ada.route("ada", id);
  if (had.points.length) expect(route, "the server has what the phone had").toEqual(had.points);
  const since = rider.recorded.slice(before.length);
  expect(route.slice(0, points.length), "what the first tab had written").toEqual(points);
  expect(lost(route.slice(points.length), since), "and all that the second one recorded").toBeNull();
});
