import { Person, sameMoment } from "../support/api";
import { expect, test } from "../support/fixtures";
import { destinationOf } from "../support/geo";
import { rideRow } from "../support/infra";
import { TEXT } from "../support/screen";
import { by, left, named } from "../support/wait";

// ACCEPTANCE.md J4. Too late, and not yours.

test.use({ where: "J4" });

test("J4 too late, and not yours", async ({ journey }) => {
  const [ada, ben, dee] = [await journey.rider("ada"), await journey.rider("ben"), await journey.driver("dee")];
  await dee.onDuty(300);
  let bens = "";

  await test.step("1. Ada cancels while Dee has the offer, and Ben requests at once", async () => {
    await ben.getPrice();
    await ada.getPrice();
    const adas = await ada.request();
    const offer = await dee.isAsked(adas.id, adas.at + 60_000);
    const { done, at } = ada.pressCancel();
    const [, asked] = await Promise.all([
      dee.app.gone(dee.app.offer({ offer }), at + 4000, "the offer leaves Dee's screen within 4 s"),
      done.then(() => ben.request()),
    ]);
    bens = asked.id;
    await dee.isAsked(bens, asked.at + 60_000, "Dee is asked for Ben");
    expect((await dee.person.now()).restingUntil, "without a rest").toBeNull();
    expect((await journey.offers(adas.id)).map((o) => o.outcome)).toEqual(["WITHDRAWN"]);
  });

  await test.step("2. Dee lets it run out, and accepts after its end", async () => {
    const [offer] = await journey.offers(bens);
    await named((await dee.endOfOffer(offer.id)) + 200);
    const answer = await dee.person.answer(offer.id, "ACCEPT");
    expect(answer, "too late").toMatchObject({ status: 409, body: { code: "offer-over", detail: expect.stringMatching(TEXT.tooLate) } });
    expect(await journey.ride(bens), "Ben's ride isn't Dee's").toMatchObject({ driver: null, matchedAt: null });
    expect((await dee.person.now()).ride).toBeNull();
    await expect(ben.app.by("driver-name"), "and Ben sees no driver").toBeHidden();

    // The same on the screen, whose card goes when the offer ends: Dee presses in its last moment, and the network brings it a moment after the end.
    await ben.cancel();
    await journey.isCancelled(bens);
    const again = await ben.rides();
    const late = await dee.sees(again.id, again.at + 60_000);
    const end = await dee.endOfOffer(late);
    await dee.page.route((url) => url.pathname === `/api/driver/offers/${late}`, async (route) => {
      await named(end + 200);
      await route.continue();
    });
    await named(end - 1000);
    const said = dee.page.waitForResponse((r) => new URL(r.url()).pathname === `/api/driver/offers/${late}`);
    await dee.app.by("accept").click({ timeout: 800 });
    expect((await said).status(), "409 again").toBe(409);
    await expect(dee.app.seen("too-late"), "Dee reads that it was too late").toContainText(TEXT.tooLate);
    expect(await journey.ride(again.id), "Ben's ride isn't Dee's").toMatchObject({ driver: null, matchedAt: null });
    await ben.cancel();
    await journey.isCancelled(again.id);
  });

  await test.step("3. Ada cancels after Dee has accepted", async () => {
    const adas = await ada.rides();
    await dee.answers(adas.id, "accept", adas.at + 60_000);
    await ada.isMatched(adas.id, adas.at + 60_000);
    await ben.getPrice();
    await expect(dee.app.by("ride-cancelled"), "setup: Dee's screen doesn't say so yet").toBeHidden();
    const { done, at } = ada.pressCancel();
    await Promise.all([done, expect(dee.app.by("ride-cancelled"), "Dee is told within 4 s").toBeVisible({ timeout: left(at + 4000, "Dee is told within 4 s") })]);
    const next = await ben.request();
    await dee.isAsked(next.id, next.at + 60_000, "the next request reaches Dee");
    await ben.cancel();
    await journey.isCancelled(next.id);
  });

  await test.step("4. twelve times: an acceptance and a cancellation of the search at the same moment", async () => {
    let accepted = 0;
    for (let n = 1; n <= 12; n++) {
      const { rideId } = await ada.person.request(await ada.person.fare(journey.area, destinationOf(journey.area)));
      const offer = await by(Date.now() + 60_000, `Dee is asked, time ${n}`, async () => {
        const now = (await dee.person.now()).offer;
        return now?.rideId === rideId && now;
      }, 100);
      const yes = { as: "dee", method: "PUT", path: `/api/driver/offers/${offer.offerId}`, body: { answer: "ACCEPT" } };
      const no = { as: "ada", method: "POST", path: `/api/rides/${rideId}/cancel`, body: { while: "MATCHING" } };
      // They go out in one go; which of them is the first by a hair changes each time.
      const [a, b] = await sameMoment(n % 2 ? [yes, no] : [no, yes]);
      const [toDee, toAda] = n % 2 ? [a, b] : [b, a];
      const outcome = `time ${n}: Dee ${toDee.status} ${toDee.body?.code ?? ""}, Ada ${toAda.status} ${toAda.body?.code ?? ""}`;
      const row = await journey.ride(rideId);
      expect([[200, 409], [409, 200]], `exactly one wins, ${outcome}`).toContainEqual([toDee.status, toAda.status]);
      if (toDee.status === 200) {
        accepted++;
        expect(row, outcome).toMatchObject({ status: "MATCHED", driver: "dee" });
        expect(toAda.body, outcome).toMatchObject({ code: "ride-changed", rideStatus: "MATCHED" });
        expect((await ada.person.cancel(rideId, "MATCHED")).status, "setup: Dee is free for the next one").toBe(200);
      } else {
        expect(row, outcome).toMatchObject({ status: "CANCELLED", driver: null, matchedAt: null });
        expect(toDee.body, outcome).toMatchObject({ code: "ride-closed" });
      }
    }
    test.info().annotations.push({ type: "race", description: `Dee won ${accepted} of 12` });
    console.log(`  J4.4: the acceptance won ${accepted} of 12`);
  });

  await test.step("5. Ben and Ada's ride", async () => {
    const adas = await ada.rides();
    await dee.answers(adas.id, "accept", adas.at + 60_000);
    await ada.isMatched(adas.id, adas.at + 60_000);
    const before = await rideRow(adas.id);
    expect(before, "setup: the row is there").toContain(adas.id);
    const stranger = new Person("ben");
    for (const headers of [{}, { "X-User-Id": "ada" }] as Record<string, string>[]) {
      const as = headers["X-User-Id"] ? "with a forged X-User-Id" : "as it is";
      for (const [what, method, path, body] of [["read", "GET", "", undefined], ["cancel", "POST", "/cancel", { while: "MATCHED" }], ["pick up", "POST", "/pickup", undefined], ["finish", "POST", "/complete", undefined]] as const) {
        const { status } = await stranger.call(method, `/api/rides/${adas.id}${path}`, body, { headers });
        expect(status, `Ben may not ${what} it, ${as}`).toBe(404);
        expect(await rideRow(adas.id), `the ride's row hasn't changed after "${what}", ${as}`).toBe(before);
      }
    }
  });
});
