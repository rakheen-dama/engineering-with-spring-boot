import { execFile } from "node:child_process";
import { everyServiceIsReady } from "../support/api";
import { expect, test } from "../support/fixtures";
import { by, named, within } from "../support/wait";
import { RUN_SH } from "./run-sh";

// `run.sh down` and `run.sh up` in the middle of a search (gap 2). The search ends with its minute, whatever was down meanwhile; nobody is
// asked for it later; trips from before are still there; and everybody goes on without touching their pages.

test.use({ where: "J3" });

const run = (...args: string[]) => new Promise<void>((ok, no) => execFile(RUN_SH, args, { timeout: 8 * 60_000 }, (e, _, err) => (e ? no(new Error(`run.sh ${args[0]}: ${err.slice(-500)}`)) : ok())));

test("down and up in the middle of a search", async ({ journey }) => {
  const [ada, ben] = [await journey.rider("ada"), await journey.rider("ben")];
  const [eli, dee] = [await journey.driver("eli"), await journey.driver("dee")];
  await dee.onDuty(300);
  const before = await ben.rides();
  await dee.answers(before.id, "accept", before.at + 60_000);
  await dee.app.by("pick-up").click();
  await dee.app.by("finish").click();
  await within(10, "Ben's trip is over", async () => (await journey.ride(before.id)).status === "COMPLETED");
  await eli.onDuty(100, 90);

  const { id, at } = await ada.rides();
  await eli.isAsked(id, at + 60_000);
  dee.answers(id, "accept", at + 60_000).catch(() => {}); // if it is quick enough to find her within the minute
  const down = Date.now();
  try {
    await run("down");
    await expect(ada.app.seen("not-answering"), "Ada reads that Kerbline isn't answering").toBeVisible({ timeout: 20_000 });
  } finally {
    // Whatever happened: nobody is left without the app.
    await run("up", "--no-build");
    await journey.lookAgain();
  }
  await within(60, "every service is ready", everyServiceIsReady);
  const back = Date.now();
  console.log(`  down and up took ${((back - down) / 1000).toFixed(0)} s`);

  const ended = await by(Math.max(at + 65_000, back + 30_000), "Ada's search is over", async () => {
    const row = await journey.ride(id);
    return row.status !== "MATCHING" && row;
  });
  console.log(`  her search ended as ${ended.status}`);
  if (ended.status === "NO_DRIVERS") {
    await expect(ada.app.seen("nobody-found"), "and she reads it, without touching the page").toBeVisible({ timeout: 15_000 });
    const asked = (await journey.offers(id)).length;
    await named(Date.now() + 15_000); // as long as J5.3
    expect(await journey.offers(id), "nobody is asked for it later").toHaveLength(asked);
  }
  if (ended.status === "MATCHED") {
    await dee.app.by("pick-up").click();
    await dee.app.by("finish").click();
    await within(10, "Ada's ride is over", async () => (await journey.ride(id)).status === "COMPLETED");
  }
  expect((await ben.person.trips()).map((t) => t.rideId), "Ben's trip from before is there").toContain(before.id);

  await within(60, "Dee is found again, without touching her page", async () => (await journey.gwen.free(journey.area)).drivers.some((d) => d.driverId === "dee"), 1000);
  const next = await ben.rides();
  await dee.answers(next.id, "accept", next.at + 60_000);
  await ben.isMatched(next.id, next.at + 60_000);
});

// Ready means ready. Temporal keeps in Postgres at which address it was a moment ago; when it came back at another one it looked for its old self
// first, and for almost a minute handed out no work, while every service said that it was up. The limit is ACCEPTANCE.md's last line: Kafka has gone
// down together with matching-service, didn't hear it leave, and keeps its partitions for a session of 10 s; an offer's way is 3 s.
test("after down and up a search reaches a driver within 13 s", async ({ journey }) => {
  const [ada, dee] = [await journey.rider("ada"), await journey.driver("dee")];
  await dee.onDuty(300);
  try {
    await run("down");
  } finally {
    await run("up", "--no-build");
    await journey.lookAgain();
  }
  await within(35, "Dee is found again, without touching her page", async () => (await journey.gwen.free(journey.area)).drivers.some((d) => d.driverId === "dee"));
  await ada.getPrice();
  const { id, at } = ada.pressRequest();
  // Waited for as long as the search lasts, so that a failure says how long it took.
  await dee.isAsked(id, at + 60_000);
  const took = (Date.now() - at) / 1000;
  console.log(`  Dee was asked ${took.toFixed(1)} s after the request`);
  expect(took, "within 13 s").toBeLessThanOrEqual(13);
});
