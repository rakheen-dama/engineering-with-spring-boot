import { driverHasTwoOffers, driverHasTwoRides, notSettled, rideHasTwoOffers } from "../support/books";
import { expect, test } from "../support/fixtures";
import { cityGoesHome } from "../support/road";
import { within } from "../support/wait";

// ACCEPTANCE.md J8. The concert is over.

test.use({ where: "J8" });

/**
 * The hundred requests come together, by the database's clock. The city sends them in one go; ride-service has 10 connections, and a request waits
 * for one for 1 s at most. Whoever gets none is told `busy` and asks again after 0.5 s (contracts/phone.md): 1 + 0.5 + 1 s, and 0.5 s for
 * the way there and back. An estimate, until it has been measured. Far below the 10 s of an offer, so all the searches are open at once.
 */
const TOGETHER = 3;

test("J8 the concert is over", async ({ journey }) => {
  const { gwen } = await journey.dispatcher();
  const at = { lat: journey.area.lat, lng: journey.area.lng };

  await test.step("150 drivers within 1.5 km, a fifth of them silent", async () => {
    await gwen.json("POST", "/api/city/drivers", { count: 150, around: at, radiusMetres: 1500, silentPercent: 20 });
    await within(60, "setup: all of them are on duty", async () => {
      const { onDuty, silent } = (await gwen.city()).drivers;
      return onDuty === 150 && silent === 30;
    });
  });

  await test.step("100 riders request at the same moment: every ride is settled within 65 s, and at least 90 are matched", async () => {
    await gwen.json("POST", "/api/city/concert", { riders: 100, at });
    await within(60, "setup: all have a price, and request", async () => (await gwen.city()).concert?.startedAt);
    // Judged by the city's own two times; a little longer is waited, so that a failure says how it stood.
    const concert = await within(75, "every rider has heard how it ended", async () => {
      const { concert } = await gwen.city();
      return concert?.settledAt ? concert : null;
    }).catch(async (e) => {
      throw new Error(`${e.message}: ${JSON.stringify((await gwen.city()).concert)}`);
    });
    const took = (Date.parse(concert.settledAt!) - Date.parse(concert.startedAt!)) / 1000;
    console.log(`  J8: ${concert.matched} of ${concert.riders} matched, ${concert.nobody} told that nobody was found, all settled after ${took.toFixed(1)} s`);
    expect(concert).toMatchObject({ riders: 100, requested: 100, failed: 0 });
    expect(concert.matched + concert.nobody, "each was matched, or told that nobody was found").toBe(100);
    expect(took, "within 65 s").toBeLessThanOrEqual(65);
    expect(concert.matched, "at least 90 are matched").toBeGreaterThanOrEqual(90);

    const rides = await journey.rides();
    expect(rides, "a hundred rides").toHaveLength(100);
    const spread = (Math.max(...rides.map((r) => r.requestedAt)) - Math.min(...rides.map((r) => r.requestedAt))) / 1000;
    console.log(`  J8: the 100 requests came within ${spread.toFixed(2)} s`);
    expect(spread, `requested at the same moment: all within ${TOGETHER} s`).toBeLessThanOrEqual(TOGETHER);
    expect(notSettled(rides, 65), "and the database says the same").toEqual([]);
    expect(rides.filter((r) => r.matchedAt !== null).length).toBeGreaterThanOrEqual(90);
  });

  await test.step("nobody ever had two at once", async () => {
    await cityGoesHome(gwen); // until the last ride is over: "ever" is all of it
    const [offers, rides] = [await journey.offers(), await journey.rides()];
    expect(offers.length, "setup: there is something to look at").toBeGreaterThanOrEqual(90);
    expect(driverHasTwoRides(rides), "no driver had two rides at once").toEqual([]);
    expect(driverHasTwoOffers(offers), "no driver had two offers open at once").toEqual([]);
    expect(rideHasTwoOffers(offers), "no ride had two offers open at once").toEqual([]);
  });
});
