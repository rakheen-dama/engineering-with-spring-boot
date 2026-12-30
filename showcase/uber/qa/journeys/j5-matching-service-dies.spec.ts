import { ready } from "../support/api";
import { expect, test } from "../support/fixtures";
import { left, named, within } from "../support/wait";

// ACCEPTANCE.md J5. Matching-service dies. Triggered from outside.

test.use({ where: "J5" });

test("J5 matching-service dies", async ({ journey }) => {
  const [ada, ben] = [await journey.rider("ada"), await journey.rider("ben")];
  const [eli, dee] = [await journey.driver("eli"), await journey.driver("dee")];
  await eli.onDuty(100, 90);
  await dee.onDuty(300);

  await test.step("1. it is killed while Eli has the offer, and started again at once", async () => {
    await ada.getPrice();
    const { id, at } = await ada.request();
    await eli.isAsked(id, at + 60_000);
    await journey.kill("matching-service");
    await journey.start("matching-service");
    const [, driver] = await Promise.all([dee.answers(id, "accept", at + 60_000), ada.isMatched(id, at + 60_000, "Ada is matched before the ride's minute is over")]);
    expect(driver).toContain("Dee");
    const offers = await journey.offers(id);
    expect(offers.map((o) => o.driver), "Eli isn't asked twice").toEqual(["eli", "dee"]);
    const row = await journey.ride(id);
    expect(row.matchedAt! < row.matchBy && row.driver === "dee").toBe(true);
    // Both can be asked again: otherwise "nobody was offered that old ride" in step 3 would say nothing.
    await dee.app.by("pick-up").click();
    await dee.app.by("finish").click();
    await within(10, "Ada's ride is over", async () => (await journey.ride(id)).status === "COMPLETED");
    await eli.app.by("back").click();
    await within(10, "Eli doesn't rest", async () => (await eli.person.now()).restingUntil === null);
  });

  let old = "";
  await test.step("2. it is killed, and Ben requests", async () => {
    await ben.getPrice();
    await journey.kill("matching-service");
    const { id, at } = await ben.request();
    old = id;
    await expect(ben.app.by("nobody-found"), "within 65 s Ben reads that nobody was found").toBeVisible({ timeout: left(at + 65_000) });
    console.log(`  J5.2: after ${((Date.now() - at) / 1000).toFixed(1)} s of 65`);
    expect(await journey.ride(id)).toMatchObject({ status: "NO_DRIVERS", driver: null });
  });

  await test.step("3. it is back, and nobody is offered that old ride", async () => {
    await journey.start("matching-service");
    await within(90, "matching-service is up", () => ready("matching-service"));
    await named(Date.now() + 15_000);
    expect(await journey.offers(old), "nobody was offered the old ride").toEqual([]);
    for (const driver of [eli, dee]) await expect(driver.app.offer(), `${driver.who}'s screen has no offer`).toBeHidden();
    const free = (await journey.gwen.free(journey.area)).drivers.map((d) => d.driverId).sort();
    expect(free, "setup: both were there to be asked").toEqual(["dee", "eli"]);
  });
});
