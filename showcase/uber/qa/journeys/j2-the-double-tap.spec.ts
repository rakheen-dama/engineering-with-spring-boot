import type { Page } from "@playwright/test";
import { Person, sameMoment } from "../support/api";
import { expect, test } from "../support/fixtures";
import { destinationOf } from "../support/geo";
import { ridePage } from "../support/people";
import { by } from "../support/wait";

// ACCEPTANCE.md J2. The double tap.

test.use({ where: "J2" });

/** The server handles the first request, and then the connection breaks: the page hears nothing. */
async function loseFirstAnswer(page: Page) {
  const handled: { fare: string; status: number }[] = [];
  await page.route((url) => url.pathname === "/api/rides", async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    const fare = route.request().postDataJSON().fareId;
    const answer = await route.fetch();
    handled.push({ fare, status: answer.status() });
    if (handled.length === 1) return route.abort("connectionreset");
    return route.fulfill({ response: answer });
  });
  return handled;
}

test("J2 the double tap", async ({ journey }) => {
  const [ada, dee] = [await journey.rider("ada"), await journey.driver("dee")];
  // ASSUMED: a tab that was open before the ride still has its form. A new one would show the ride at once (step 4).
  const secondTab = await ada.newTab(ridePage(journey.area));
  await dee.onDuty(300);
  let ride = "";

  await test.step("1. the answer to Ada's request gets lost, and the app asks again by itself", async () => {
    await ada.getPrice();
    const handled = await loseFirstAnswer(ada.page);
    const asked = await ada.request();
    ride = asked.id;
    expect(handled[0]?.status, "setup: the server had handled the first one").toBe(201);
    expect(handled.length, "the app asked again").toBeGreaterThan(1);
    expect(new Set(handled.map((h) => h.fare)).size, "for the same price").toBe(1);
    const oneRide = async () => expect((await journey.rides("ada")).map((r) => r.id), "one ride").toEqual([ride]);
    await oneRide();
    await dee.answers(ride, "accept", asked.at + 60_000);
    await ada.isMatched(ride, asked.at + 60_000);
    await oneRide();
    expect((await journey.offers()).map((o) => [o.driver, o.ride]), "one driver asked, once").toEqual([["dee", ride]]);
  });

  await test.step("2. ten requests at once for one fare of Ben's", async () => {
    const fareId = await new Person("ben").fare(journey.area, destinationOf(journey.area));
    const answers = await sameMoment(Array.from({ length: 10 }, () => ({ as: "ben", method: "POST", path: "/api/rides", body: { fareId } })));
    expect(answers.map((a) => a.status).sort(), "one 201 and nine 200").toEqual([...Array(9).fill(200), 201]);
    expect(new Set(answers.map((a) => a.body.rideId)).size, "all with the same ride").toBe(1);
    const rows = await journey.rides("ben");
    expect(rows.map((r) => [r.id, r.fare]), "one row in rides").toEqual([[answers[0].body.rideId, fareId]]);
  });

  await test.step("3. a second price in another tab, while Ada's ride goes on", async () => {
    await secondTab.askForPrice(journey.area, destinationOf(journey.area));
    await secondTab.price();
    const answer = secondTab.page.waitForResponse((r) => new URL(r.url()).pathname === "/api/rides" && r.request().method() === "POST");
    await secondTab.by("request").click();
    const refused = await answer;
    expect([refused.status(), await refused.json()], "409 ride-active").toEqual([409, expect.objectContaining({ code: "ride-active", rideId: ride })]);
    await expect(secondTab.ride(ride), "the tab shows the ride that is there").toBeVisible();
    expect((await journey.rides("ada")).map((r) => r.id), "no second row").toEqual([ride]);
  });

  await test.step("4. Ada's page is closed and opened again", async () => {
    await ada.openAgain("/");
    await expect(ada.app.ride(ride), "the ride is still there").toBeVisible();
    await by(Date.now() + 5000, "with its driver", async () => (await ada.app.by("driver-name").innerText()).includes("Dee"));
    expect((await journey.offers(ride)).map((o) => o.driver), "and still one driver was asked, once").toEqual(["dee"]);
  });
});
