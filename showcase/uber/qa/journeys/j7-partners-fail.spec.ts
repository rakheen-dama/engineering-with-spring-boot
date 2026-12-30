import { expect, test } from "../support/fixtures";
import { rests } from "../support/infra";
import { destinationOf } from "../support/geo";
import { ridePage } from "../support/people";
import { TEXT } from "../support/screen";
import { by, named } from "../support/wait";

// ACCEPTANCE.md J7. Partners fail. Triggered from outside, with the city's switches.

test.use({ where: "J7" });

test("J7 partners fail", async ({ journey }) => {
  const [ada, ben] = [await journey.rider("ada"), await journey.rider("ben")];
  const [dee, finn, gwen] = [await journey.driver("dee"), await journey.driver("finn"), await journey.dispatcher()];

  await test.step("1. the maps stop answering", async () => {
    // Finn first, alone: so Ben's ride is with him.
    await finn.onDuty(500, 180);
    const bens = await ben.rides();
    await finn.answers(bens.id, "accept", bens.at + 60_000);
    await ben.isMatched(bens.id, bens.at + 60_000);
    await dee.onDuty(300);

    await gwen.partner("maps", false);
    await ada.app.open(ridePage(journey.area));
    await ada.app.askForPrice(journey.area, destinationOf(journey.area));
    await expect(ada.app.seen("price-unavailable"), "Ada reads that there is no price").toContainText(TEXT.noPrice, { timeout: 30_000 });
    await expect(ada.app.by("price"), "and sees none").toBeHidden();

    await finn.app.by("pick-up").click();
    await ben.sees(bens.id, "PICKED_UP", Date.now() + 10_000, "Ben's ride can be picked up");
    await finn.app.by("finish").click();
    await by(Date.now() + 10_000, "and finished", async () => (await journey.ride(bens.id)).status === "COMPLETED");
    await finn.app.by("off-duty").click(); // from here on Dee is the one on duty

    await gwen.partner("maps", true);
    await ada.app.askForPrice(journey.area, destinationOf(journey.area));
    expect(await ada.app.price(), "the maps are back, and Ada gets a price").toBeGreaterThan(200);
  });

  await test.step("2. the push provider refuses everything, for 10 s", async () => {
    // Throughout: asked all the time, of the API and of the database.
    const rested: string[] = [];
    let [watching, looks] = [true, 0];
    const watch = (async () => {
      while (watching) {
        const [now, row] = await Promise.all([dee.person.now(), rests("dee")]);
        if (now.restingUntil || row) rested.push(`restingUntil ${now.restingUntil}, in drivers: ${row}`);
        looks++;
        await new Promise((r) => setTimeout(r, 250));
      }
    })();
    try {
      await gwen.partner("push", false);
      const { id, at } = await ada.request();
      const yes = dee.answers(id, "accept", at + 60_000);
      yes.catch(() => {});
      await named(at + 10_000);
      const tried = await journey.offers(id);
      expect(tried.length, "setup: somebody would have been asked").toBeGreaterThan(0);
      expect(tried.map((o) => o.outcome), "setup: and nobody could accept").not.toContain("ACCEPTED");
      const back = Date.now();
      await Promise.all([ada.isMatched(id, back + 12_000, "Ada is matched within 12 s of that"), gwen.partner("push", true)]);
      console.log(`  J7.2: ${((Date.now() - back) / 1000).toFixed(1)} s after the pushes were back, of 12; ${tried.length} offers were withdrawn before`);
      await yes;
    } finally {
      watching = false;
      await watch;
    }
    expect(looks, "setup: it was looked at all the time").toBeGreaterThan(20);
    expect(rested, "Dee was never put to rest").toEqual([]);
  });
});
