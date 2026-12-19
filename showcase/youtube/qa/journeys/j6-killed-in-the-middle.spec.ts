import { sixtySeconds } from "../support/files";
import { expect, test } from "../support/fixtures";
import { done, tries } from "../support/screen";
import { publishedPieces, staysTheOnlyRun } from "../support/stack";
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
  // Clip A is playing when it happens, so that looking at it holds nothing up.
  const { at: opened } = await hers.app.play(clipA);
  await hers.player.expectRunning(opened + 10_000);

  const atTheKill = await by(Date.now() + 90_000, "5 pieces are done", async () => {
    const steps = await tomas.stepsNow(id);
    return steps?.pieces && steps.pieces.done >= 5 && steps.pieces;
  });
  await journey.without("processing-service", "kill", async (startAgain) => {
    // Started again at once; what step 1 asks for is looked at in the seconds it needs to come up.
    const [atKill, mark] = [await bench.app.map(), await hers.player.mark()];
    const started = startAgain();
    const ready = by(started + 60_000, "processing-service is ready", async () => (await journey.ready("processing-service")) && Date.now(), 100);
    ready.catch(() => {});

    await test.step("1. processing-service was killed", async () => {
      // Nobody is there to ask how far it was, so storage says it: what it has now is all there was.
      const there = (await publishedPieces(id)).length;
      console.log(`  ${atTheKill.done} of ${atTheKill.total} pieces done when it was asked for, ${there} in storage after the kill`);
      expect(atTheKill.total).toBe(45);
      for (const pieces of [atTheKill.done, there]) expect(pieces >= 5 && pieces <= 25, `${pieces} pieces: killed in the middle`).toBe(true);
      expect(atKill.length, "the map is there").toBe(45);
      expect(done(atKill)).toBeGreaterThan(0);

      const away = bench.page.getByTestId("processing-away");
      await by(started + 20_000, "the page says so, and the map shows what it showed at the kill", async () => {
        // Both in one look at the page: the notice goes when processing is back, and then the map may go on.
        const [notice, map] = [await away.isVisible(), await bench.app.map()];
        if (!notice || !(await away.isVisible())) return false;
        await expect(away).toContainText("Processing isn't answering", { timeout: 500 });
        expect(map, "the map keeps what it showed").toEqual(atKill);
        return true;
      }, 50);
      console.log(`  said so ${((Date.now() - started) / 1000).toFixed(1)} s after the kill`);
      expect((await tomas.clip(id)).status).toBe("processing");
      await hers.player.watch(3);
      const back = await ready;
      await hers.player.expectNoStalls("clip A while processing is dead", mark);
      console.log(`  ready ${((back - started) / 1000).toFixed(1)} s after the start`);
    });

    await test.step("2. it is back", async () => {
      const clip = await tomas.becomes(id, "ready", started + 180_000);
      const pieces = clip.processing!.pieces!;
      console.log(`  the clip is ready ${((Date.now() - started) / 1000).toFixed(1)} s after the start, with ${pieces.tries} tries`);
      expect(pieces).toMatchObject({ total: 45, done: 45 });
      expect(pieces.tries).toBeGreaterThanOrEqual(45);
      expect(pieces.tries, "no more than the three that were running were done twice").toBeLessThanOrEqual(48);
      await expect(bench.app.status()).toHaveAttribute("data-status", "ready", { timeout: 15_000 });
      const map = await bench.app.map();
      expect({ done: done(map), tries: tries(map) }, "the map says the same").toEqual({ done: 45, tries: pieces.tries });
      expect((await staysTheOnlyRun(id, Date.now())).status, "one run").toBe("completed");

      await hers.app.go("shelf");
      await hers.app.play(id);
      const end = await hers.player.toTheEnd();
      for (const length of [end.length, (await ines.watch(id)).lengthSeconds]) expect(Math.abs(length - 60), `${length} s long`).toBeLessThanOrEqual(0.5);
    });
  });
});
