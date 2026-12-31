import { mkdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { expect, test } from "../support/fixtures";
import { within } from "../support/wait";

// Pictures of every screen for the README (../docs/screens/), on the running app: Ada rides with Dee, and Gwen looks on. Not a journey.
//   npm run explore -- screens

const folder = fileURLToPath(new URL("../../docs/screens/", import.meta.url));

test.use({ where: "J1" });

test("the screens, for the README", async ({ journey }) => {
  mkdirSync(folder, { recursive: true });
  const [ada, dee, gwen] = [await journey.rider("ada"), await journey.driver("dee"), await journey.dispatcher()];
  const picture = async (whose: { page: typeof ada.page }, name: string) => void (await whose.page.screenshot({ path: `${folder}${name}.png` }));
  await dee.onDuty(700, 60);
  await ada.getPrice();
  await picture(ada, "price");
  const { id, at } = await ada.request();
  await dee.sees(id, at + 20_000);
  await picture(dee, "offer");
  await picture(ada, "searching");
  await dee.app.by("accept").click();
  await ada.isMatched(id, at + 30_000);
  await within(30, "the car has moved", async () => {
    const car = await ada.app.car();
    return car && Math.hypot(car.lat - dee.place.lat, car.lng - dee.place.lng) > 0.002;
  });
  await picture(ada, "ride");
  await dee.app.by("pick-up").click();
  await dee.app.by("finish").click();
  await within(10, "the ride is over", async () => (await journey.ride(id)).status === "COMPLETED");
  await ada.app.go("/trips");
  await expect(ada.app.trip(id)).toHaveAttribute("data-status", "COMPLETED");
  await picture(ada, "trips");

  // A small concert, for the dispatcher's map and list.
  const { lat, lng } = journey.area;
  await journey.gwen.json("POST", "/api/city/drivers", { count: 40, around: { lat, lng }, radiusMetres: 3000, silentPercent: 20 });
  await within(30, "they are on duty", async () => (await journey.gwen.city()).drivers.onDuty === 40);
  await journey.gwen.json("POST", "/api/city/concert", { riders: 12, at: { lat, lng } });
  await within(30, "some are matched, some still look", async () => {
    const rides = (await journey.rides()).filter((r) => r.rider.startsWith("fan-"));
    return rides.some((r) => r.status !== "MATCHING") && rides.some((r) => r.status === "MATCHING");
  });
  await gwen.page.waitForTimeout(2500); // her next look
  await picture(gwen, "dispatch");
  await gwen.app.by("behind-the-scenes").click();
  await gwen.page.waitForTimeout(1500);
  await picture(gwen, "behind-the-scenes");
  await within(65, "every fan has heard how it ended", async () => (await journey.gwen.city()).concert?.settledAt);
});
