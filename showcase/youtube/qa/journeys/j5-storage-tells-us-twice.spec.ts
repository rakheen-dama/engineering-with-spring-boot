import { announcedAgain } from "../support/api";
import { sixtySeconds } from "../support/files";
import { expect, test } from "../support/fixtures";
import { forgetRun, published, resultOf, row, runs, sendEvent, staysTheOnlyRun, theOnlyRun } from "../support/stack";
import { by, left } from "../support/wait";

// ACCEPTANCE.md J5. Storage tells us twice, and nobody is there the first time. Triggered from outside.

test("J5 storage tells us twice, and nobody is there the first time", async ({ journey }) => {
  test.setTimeout(10 * 60_000);
  const { tomas } = journey;
  const clipA = await journey.clipA();
  const [bench, hers] = [await journey.device("Tomas"), await journey.device("Ines")];
  const reached = { status: 204, processing: "204" }; // by the relay's log it was processing-service that answered, not the relay
  let id = "";

  await journey.without("processing-service", "stop", async (startAgain) => {
    await test.step("1. processing-service is stopped, and Tomas uploads a clip of 60 s", async () => {
      const upload = await journey.upload(bench, tomas, await sixtySeconds(), "J5 sixty seconds");
      id = upload.id;
      await upload.finished;
      await bench.app.openOwn(id);
      await expect(bench.app.status()).toHaveAttribute("data-status", "uploaded", { timeout: 20_000 });
      await expect(bench.page.getByText(/uploaded, waiting for processing/i).first()).toBeVisible();
      const { at } = await hers.app.play(clipA);
      await hers.player.expectRunning(at + 10_000);
      await hers.player.watch(5);
      await hers.player.expectNoStalls("clip A while processing is away");
      expect((await tomas.clip(id)).status, "nobody has begun with it").toBe("uploaded");
    });

    await test.step("2. processing-service is back", async () => {
      const deadline = startAgain() + 180_000;
      const first = await by(deadline, "the first piece is done", async () => {
        const steps = await tomas.stepsNow(id);
        return steps?.pieces && steps.pieces.done >= 1 && steps;
      }, 100);
      const before = announcedAgain(first.facts);
      for (const time of ["once", "twice"]) expect(await sendEvent(id), `the event, ${time}`).toEqual(reached);
      const told = Date.now();
      const then = await tomas.steps(id);
      console.log(`  two events between ${first.pieces!.done} and ${then.pieces!.done} pieces of ${then.pieces!.total}`);
      expect(first.pieces!.total).toBe(45);
      expect(then.pieces!.done, "it was still being transcoded when both had been answered").toBeLessThan(45);
      expect(announcedAgain(then.facts) - before, "processing-service understood both").toBeGreaterThanOrEqual(2);

      const clip = await tomas.becomes(id, "ready", deadline);
      console.log(`  ready ${((180_000 - left(deadline)) / 1000).toFixed(0)} s after the start`);
      expect(clip.processing!.pieces).toEqual({ total: 45, done: 45, tries: 45 });
      expect(await resultOf(id, await staysTheOnlyRun(id, told))).toEqual({ outcome: "published" });
      await expect(bench.app.status(), "and the page shows it by itself").toHaveAttribute("data-status", "ready", { timeout: 15_000 });
    });
  });

  await test.step("3. the event again; and once more when Temporal has forgotten the run", async () => {
    const [files, version, run] = [await published(id), await row(id), await theOnlyRun(id)];
    expect(files.filter((f) => f.key.endsWith(".m4s")).length, "storage has its files").toBeGreaterThanOrEqual(45);
    const seen = new Set<string>();
    let watching = true;
    const looking = (async () => {
      while (watching) seen.add((await tomas.clip(id)).status);
    })();
    try {
      expect(await sendEvent(id)).toEqual(reached);
      expect(await staysTheOnlyRun(id, Date.now()), "no second run, also not a late one").toEqual(run);

      await forgetRun(id);
      expect(await sendEvent(id)).toEqual(reached);
      const last = Date.now();
      const again = await by(last + 10_000, "a new run has ended", async () => {
        const [only, ...more] = await runs(id);
        return only?.status === "completed" && !more.length && only;
      });
      expect(again.runId).not.toBe(run.runId);
      expect(await resultOf(id, again)).toEqual({ outcome: "nothing-to-do", reason: "already-published" });
      expect((await staysTheOnlyRun(id, last)).runId, "and no other follows").toBe(again.runId);
    } finally {
      watching = false;
      await looking;
    }
    expect(await published(id), "every file has the time stamp it had").toEqual(files);
    expect([...seen], "whenever somebody looked it was ready").toEqual(["ready"]);
    expect(await row(id), "and between the looks too: every change would have added one to the version").toEqual(version);
  });
});
