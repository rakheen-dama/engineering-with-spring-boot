import { sixtySeconds } from "../support/files";
import { expect, test } from "../support/fixtures";
import { done, tries } from "../support/screen";
import { publishedPieces, theOnlyRun } from "../support/stack";
import { by } from "../support/wait";

// ACCEPTANCE.md J6. processing-service is killed in the middle of a clip. Triggered from outside.

test("J6 processing-service is killed in the middle of a clip", async ({ journey }) => {
  test.setTimeout(10 * 60_000);
  const { tomas, ines } = journey;
  const clipA = await journey.clipA();
  const [bench, hers] = [await journey.device("Tomas"), await journey.device("Ines")];
  const upload = await journey.upload(bench, tomas, await sixtySeconds(), "J6 sixty seconds");
  const { id } = upload;
  await upload.finished;
  await bench.app.openOwn(id);

  const atTheKill = await by(Date.now() + 90_000, "5 pieces are done", async () => {
    const steps = await tomas.stepsNow(id);
    return steps?.pieces && steps.pieces.done >= 5 && steps.pieces;
  });
  await journey.without("processing-service", "kill", async (startAgain) => {
    await test.step("1. processing-service is killed", async () => {
      // Nobody is left to ask how far it was, so storage says it: what it has now is all there was.
      const there = (await publishedPieces(id)).length;
      console.log(`  ${atTheKill.done} of ${atTheKill.total} pieces done when it was asked for, ${there} in storage after the kill`);
      expect(atTheKill.total).toBe(45);
      for (const pieces of [atTheKill.done, there]) expect(pieces >= 5 && pieces <= 25, `${pieces} pieces: killed in the middle`).toBe(true);
      expect((await tomas.clip(id)).status).toBe("processing");

      const away = bench.page.getByTestId("processing-away");
      await expect(away).toBeVisible({ timeout: 20_000 });
      await expect(away).toContainText("Processing isn't answering");
      const map = await bench.app.map();
      expect(map.length, "the map is still there").toBe(45);
      expect(done(map)).toBeGreaterThan(0);
      const { at } = await hers.app.play(clipA);
      await hers.player.expectRunning(at + 10_000);
      await hers.player.watch(5);
      await hers.player.expectNoStalls("clip A while processing is dead");
      expect(await bench.app.map(), "the map keeps what it showed").toEqual(map);
      await expect(away).toBeVisible();
    });

    await test.step("2. it is started again", async () => {
      const started = startAgain();
      await by(started + 60_000, "processing-service is ready", () => journey.ready("processing-service"));
      console.log(`  ready ${((Date.now() - started) / 1000).toFixed(1)} s after the start`);
      const clip = await tomas.becomes(id, "ready", started + 180_000);
      const pieces = clip.processing!.pieces!;
      console.log(`  the clip is ready ${((Date.now() - started) / 1000).toFixed(1)} s after the start, with ${pieces.tries} tries`);
      expect(pieces).toMatchObject({ total: 45, done: 45 });
      expect(pieces.tries).toBeGreaterThanOrEqual(45);
      expect(pieces.tries, "no more than the three that were running were done twice").toBeLessThanOrEqual(48);
      await expect(bench.app.status()).toHaveAttribute("data-status", "ready", { timeout: 15_000 });
      const map = await bench.app.map();
      expect({ done: done(map), tries: tries(map) }, "the map says the same").toEqual({ done: 45, tries: pieces.tries });
      expect((await theOnlyRun(id)).status, "one run").toBe("completed");

      await hers.app.go("shelf");
      await hers.app.play(id);
      const end = await hers.player.toTheEnd();
      for (const length of [end.length, (await ines.watch(id)).lengthSeconds]) expect(Math.abs(length - 60), `${length} s long`).toBeLessThanOrEqual(0.5);
    });
  });
});
