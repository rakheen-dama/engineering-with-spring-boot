import { expect, test } from "../support/fixtures";
import { setClock } from "../support/clock";
import { written } from "../support/journal";
import { lost } from "../support/rider";

// Independent QA: what a phone does that the journeys don't. A clock that jumps in the middle of a ride; ten finished rides waiting at once;
// a full storage quota. Each ends saved with every point, or says why not.

for (const [name, jump] of [["back five seconds", -5_000], ["back an hour", -3_600_000], ["forward ten minutes", 600_000]] as const) {
  test(`the clock jumps ${name} in the middle of a ride`, async ({ journey }) => {
    const { ada } = journey;
    const phone = await journey.device("ada", { clock: true });
    const { rider } = phone;
    const id = await phone.start({ type: "RIDE" });
    await rider.ride(12);
    const before = rider.recorded.length;
    await setClock(phone.page, jump);
    await rider.ride(12);
    await phone.press("finish");
    const had = written(await phone.journal(), id);
    console.log(`  journal: ${had.points.length} points, states ${had.states.map((s) => `${s.state}@${s.at}`).join(" ")}`);
    const deadline = Date.now() + 20_000;
    let answer = await ada.call("GET", `/api/athletes/ada/activities/${id}`);
    while (answer.status !== 200 && Date.now() < deadline) {
      await phone.page.waitForTimeout(1000);
      answer = await ada.call("GET", `/api/athletes/ada/activities/${id}`);
    }
    const journal = await phone.journal();
    const recording = journal.recordings.find((r) => r.activityId === id);
    console.log(`  server ${answer.status}; phone: ${recording?.status ?? "nothing left"} ${JSON.stringify(recording?.refusal ?? "")}`);
    await setClock(phone.page, 0);
    expect(answer.status, "the ride is saved").toBe(200);
    const route = await ada.route("ada", id);
    console.log(`  saved: ${route.length} points, ${answer.body.distanceMeters} m, moving ${answer.body.movingSeconds} s, elapsed ${answer.body.elapsedSeconds} s`);
    expect(lost(route, rider.recorded.map((f, i) => (i < before ? f : { ...f, at: f.at + jump, told: f.told + jump }))), "every point").toBeNull();
  });
}

test("ten finished rides wait at once, then the signal comes", async ({ journey }) => {
  const { ada } = journey;
  const phone = await journey.device("ada");
  await phone.context.setOffline(true);
  const rides: { id: string; given: typeof phone.rider.recorded }[] = [];
  for (let i = 0; i < 10; i++) {
    if (i) await phone.newRide();
    const id = await phone.start({ type: i % 2 ? "RUN" : "RIDE" });
    await phone.rider.ride(6);
    await phone.press("finish");
    rides.push({ id, given: [...phone.rider.recorded] });
  }
  for (const { id } of rides) await expect(phone.app.onThisPhone(id)).toHaveAttribute("data-status", /waiting|saving/);
  console.log(`  offline: ${JSON.stringify(await Promise.all(rides.map(async ({ id }) => [await phone.app.onThisPhone(id).getAttribute("data-status"), (await phone.app.onThisPhone(id).innerText()).replace(/\s+/g, " ").slice(0, 60)])))}`);
  await phone.page.screenshot({ path: test.info().outputPath("ten-waiting.png"), fullPage: true });
  const online = Date.now();
  await phone.context.setOffline(false);
  for (const { id, given } of rides) {
    const saved = await journey.saved(phone, id, online + 30_000).catch((e) => {
      throw new Error(`${id} not saved ${((Date.now() - online) / 1000).toFixed(1)} s after the signal: ${e.message}`);
    });
    expect(lost(await ada.route("ada", id), given), `ride ${id}`).toBeNull();
    expect(saved.points).toBe(given.length);
  }
  console.log(`  all ten saved ${((Date.now() - online) / 1000).toFixed(1)} s after the signal`);
});

test("the phone's storage is full", async ({ journey }) => {
  const { ada } = journey;
  const phone = await journey.device("ada");
  const cdp = await phone.context.newCDPSession(phone.page);
  const { usage } = await phone.page.evaluate(() => navigator.storage.estimate());
  await cdp.send("Storage.overrideQuotaForOrigin", { origin: new URL(phone.page.url()).origin, quotaSize: Math.ceil((usage ?? 0) + 2048) });
  console.log(`  quota set to usage ${usage} + 2 KB: ${JSON.stringify(await phone.page.evaluate(() => navigator.storage.estimate()))}`);
  const errors: string[] = [];
  phone.page.on("console", (m) => m.type() === "error" && errors.push(m.text()));
  phone.page.on("pageerror", (e) => errors.push(e.message));
  const id = await phone.start({ type: "RIDE" }).catch((e) => `none (${e.message.split("\n")[0]})`);
  await phone.rider.ride(30);
  await phone.page.screenshot({ path: test.info().outputPath("quota-recording.png") });
  console.log(`  recorder: ${await phone.app.state()}; page says: ${(await phone.page.locator("main").innerText()).replace(/\s+/g, " ").slice(0, 300)}`);
  await phone.press("finish");
  await phone.page.waitForTimeout(8000);
  await phone.page.screenshot({ path: test.info().outputPath("quota-finished.png") });
  const answer = id.startsWith("none") ? { status: 0 } : await ada.call("GET", `/api/athletes/ada/activities/${id}`);
  const route = answer.status === 200 ? await ada.route("ada", id) : [];
  console.log(`  id ${id}; server ${answer.status}, ${route.length} of ${phone.rider.recorded.length} points; errors: ${errors.slice(0, 5).join(" | ")}`);
  await cdp.send("Storage.overrideQuotaForOrigin", { origin: new URL(phone.page.url()).origin });
  expect(answer.status, "a ride recorded with a full storage is saved, or the page said it couldn't keep it").toBe(200);
  expect(lost(route, phone.rider.recorded), "every point").toBeNull();
});
