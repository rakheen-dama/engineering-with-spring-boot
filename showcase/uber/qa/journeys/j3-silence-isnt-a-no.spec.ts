import { rideHasTwoOffers } from "../support/books";
import { expect, test } from "../support/fixtures";
import { by, named } from "../support/wait";

// ACCEPTANCE.md J3. Silence isn't a no.

test.use({ where: "J3" });

test("J3 silence isn't a no", async ({ journey }) => {
  const [ada, ben, cas] = [await journey.rider("ada"), await journey.rider("ben"), await journey.rider("cas")];
  const [eli, dee, finn] = [await journey.driver("eli"), await journey.driver("dee"), await journey.driver("finn")];
  await eli.onDuty(100, 90);
  await dee.onDuty(300, 0);
  await finn.onDuty(500, 180);
  // Ben and Cas have their prices before it begins: what counts afterwards is when they request.
  await Promise.all([ben.getPrice(), cas.getPrice()]);
  let elisOfferRanOut = 0; // by the database's clock

  await test.step("1. Eli is silent, Dee declines, Finn accepts", async () => {
    await ada.getPrice();
    const { id, at } = await ada.request();
    const [fromEli, fromDee, fromFinn, driver] = await Promise.all([
      eli.sees(id, at + 60_000), dee.answers(id, "decline", at + 60_000), finn.answers(id, "accept", at + 60_000),
      ada.isMatched(id, at + 30_000, "Ada is matched within 30 s"),
    ]).catch(async (e) => {
      // Waiting for somebody who isn't asked says less than who was.
      const asked = (await journey.offers(id)).map((o) => o.driver);
      throw asked.every((d, i) => d === ["eli", "dee", "finn"][i]) ? e : new Error(`Eli, Dee and Finn aren't asked in that order, but: ${asked.join(", ")}`);
    });
    expect(driver).toContain("Finn");
    const offers = await journey.offers(id);
    expect(offers.map((o) => [o.driver, o.outcome]), "asked in that order").toEqual([["eli", null], ["dee", "DECLINED"], ["finn", "ACCEPTED"]]);
    expect(offers.map((o) => o.id), "the offers on their screens are those in offers").toEqual([fromEli, fromDee, fromFinn]);
    expect(rideHasTwoOffers(offers), "never two at once").toEqual([]);
    elisOfferRanOut = offers[0].expiresAt;
  });

  let bens = "";
  await test.step("2. Ben requests: Dee is asked, Eli isn't", async () => {
    const { id, at } = await ben.request();
    bens = id;
    expect((await journey.ride(id)).requestedAt - elisOfferRanOut, "setup: less than 2 minutes after Eli's offer ran out").toBeLessThan(120_000);
    await dee.answers(id, "decline", at + 60_000);
    // Eli stands nearest: if he didn't rest, he would have been asked before her. And if he only came last, he would be asked now: from one offer
    // to the next it is 2.5 s, and 3.5 s with a round that found nobody (ACCEPTANCE.md, "How the limits add up").
    await named(Date.now() + 6000);
    expect((await journey.offers(id)).map((o) => [o.driver, o.outcome]), "Eli isn't asked, not even last").toEqual([["dee", "DECLINED"]]);
    expect((await journey.ride(id)).status, "setup: and Ben's search goes on").toBe("MATCHING");
    await expect(eli.app.offer(), "and his screen has no offer").toBeHidden();
  });

  await test.step("3. Ben cancels, Eli is back, and Cas requests: Eli is asked", async () => {
    await ben.cancel();
    await journey.isCancelled(bens);
    await eli.app.by("back").click();
    await by(Date.now() + 10_000, "Eli doesn't rest any more", async () => (await eli.person.now()).restingUntil === null);
    const { id, at } = await cas.request();
    expect((await journey.ride(id)).requestedAt - elisOfferRanOut, "setup: his rest hadn't ended by itself").toBeLessThan(120_000);
    await eli.isAsked(id, at + 60_000);
    expect((await journey.offers(bens)).map((o) => o.driver), "and never for Ben's ride").not.toContain("eli");
  });
});
