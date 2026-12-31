import { expect, test } from "../support/fixtures";
import { REDIS } from "../support/infra";
import { TEXT } from "../support/screen";
import { by, first, named } from "../support/wait";

// ACCEPTANCE.md J6. Redis forgets everybody. Triggered from outside.

test.use({ where: "J6" });

test("J6 Redis forgets everybody", async ({ journey }) => {
  const [ada, dee, finn] = [await journey.rider("ada"), await journey.driver("dee"), await journey.driver("finn")];
  await dee.onDuty(300);
  await finn.onDuty(600, 180);

  await test.step("1. all three servers die while Ada is on her way", async () => {
    const { id, at } = await ada.rides();
    // One of the two: whoever is asked says yes.
    const his = await first([dee, finn].map((d) => d.answers(id, "accept", at + 60_000).then(() => d)), "one of the two is asked");
    await ada.isMatched(id, at + 60_000);
    await expect(ada.app.seen("car"), "setup: Ada sees the car").toHaveAttribute("data-lat", /\d/);
    await expect(ada.app.by("car-unavailable"), "and the page doesn't say otherwise").toBeHidden();
    await Promise.all(REDIS.map((s) => journey.kill(s)));
    await expect(ada.app.seen("car-unavailable"), "Ada's page says that it doesn't know where the car is").toContainText(TEXT.carUnknown);

    await his.app.by("pick-up").click();
    await ada.sees(id, "PICKED_UP", Date.now() + 10_000, "the pickup works, and Ada's page goes on");
    await expect(ada.app.by("car-unavailable"), "it still doesn't know").toBeVisible();
    await his.app.by("finish").click();
    await by(Date.now() + 10_000, "the finish works", async () => (await journey.ride(id)).status === "COMPLETED");
    await expect(ada.app.ride(id, "PICKED_UP"), "and Ada's page knows").toBeHidden();
  });

  await test.step("2. Ada requests again, and 10 s later the three are back, empty", async () => {
    const { id, at } = await ada.rides();
    const says = [dee, finn].map((d) => d.answers(id, "accept", at + 60_000));
    for (const s of says) s.catch(() => {}); // only one of them is asked
    await named(at + 10_000);
    expect(await journey.ride(id), "setup: nobody was found without Redis").toMatchObject({ status: "MATCHING" });
    const started = Date.now();
    await Promise.all([ada.isMatched(id, started + 20_000, "Ada is matched within 20 s of the start"), ...REDIS.map((s) => journey.start(s))]);
    console.log(`  J6.2: ${((Date.now() - started) / 1000).toFixed(1)} s after the start, of 20`);
  });
});
