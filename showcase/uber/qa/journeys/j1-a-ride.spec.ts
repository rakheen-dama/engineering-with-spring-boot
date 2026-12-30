import { metresBetween } from "../support/geo";
import { expect, test } from "../support/fixtures";
import { CARS } from "../support/screen";
import { by, left } from "../support/wait";

// ACCEPTANCE.md J1. A ride.

test.use({ where: "J1" });

test("J1 a ride", async ({ journey }) => {
  const { area } = journey;
  const [ada, dee] = [await journey.rider("ada"), await journey.driver("dee")];
  let ride = "";
  let price = 0;

  await test.step("1. Dee is on duty 400 m away, and Ada requests", async () => {
    await dee.onDuty(400);
    price = await ada.getPrice();
    const { id, at } = ada.pressRequest();
    await dee.isAsked(id, at + 6000, "Dee sees the offer within 6 s");
    ride = await id;
  });

  await test.step("2. Dee accepts, and drives to the pickup", async () => {
    const [name, car, plate] = CARS.dee;
    const [why, by4] = ["within 4 s Ada sees Dee's name, car and plate", Date.now() + 4000];
    await Promise.all([
      dee.app.by("accept").click(),
      ada.sees(ride, "MATCHED", by4, "Ada is matched within 4 s"),
      ...([["driver-name", name], ["driver-car", car], ["driver-plate", plate]] as const).map(([id, text]) => expect(ada.app.seen(id), why).toContainText(text, { timeout: left(by4, why) })),
    ]);

    // Dee drives at 12 m/s, and her car moves on the map at least every 10 s (ACCEPTANCE.md, "How the limits add up").
    const first = await by(Date.now() + 10_000, "the car is on Ada's map", () => ada.app.car(), 100);
    const way = [metresBetween(first, area)];
    await by(Date.now() + 25_000, "the car on Ada's map moves towards the pickup: 100 m closer, in two moves or more", async () => {
      const metres = metresBetween((await ada.app.car())!, area);
      if (Math.abs(metres - way.at(-1)!) > 1) way.push(metres);
      return way.length > 2 && way[0] - metres > 100;
    }, 200).catch((e) => {
      throw new Error(`${e.message}; metres to the pickup: ${way.map(Math.round).join(", ")}`);
    });
    expect(way.every((m, i) => !i || m < way[i - 1]), `always closer: ${way.map(Math.round).join(", ")}`).toBe(true);
  });

  await test.step("3. Dee picks up and finishes, and both have the trip", async () => {
    await dee.app.by("pick-up").click();
    await ada.sees(ride, "PICKED_UP", Date.now() + 10_000);
    await dee.app.by("finish").click();
    await by(Date.now() + 10_000, "the ride is over", async () => (await journey.ride(ride)).status === "COMPLETED");
    for (const one of [ada, dee]) {
      await one.app.go("/trips");
      const trip = one.app.trip(ride);
      await expect(trip, `${one.who} has the trip`).toBeVisible();
      await expect(trip).toHaveAttribute("data-status", "COMPLETED");
      await expect(trip, `${one.who} sees the price Ada was told`).toHaveAttribute("data-cents", String(price));
    }
    await dee.app.go("/drive");
    const again = await ada.rides();
    expect(again.id, "another ride").not.toBe(ride);
    await dee.isAsked(again.id, again.at + 60_000, "Dee is asked again");
  });
});
