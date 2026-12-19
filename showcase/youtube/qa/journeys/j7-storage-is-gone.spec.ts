import { sixtySeconds, twelveSeconds } from "../support/files";
import { expect, test } from "../support/fixtures";
import { edgeLog, isRunning, published, take } from "../support/stack";
import { isMedia } from "../support/traffic";
import { by, left, named } from "../support/wait";

// ACCEPTANCE.md J7. Storage is gone for two minutes. Triggered from outside.

test("J7 storage is gone for two minutes", async ({ journey }) => {
  test.setTimeout(12 * 60_000);
  const { tomas, wil } = journey;
  const clipA = await journey.clipA();
  const [bench, his] = [await journey.device("Tomas"), await journey.device("Wil")];
  const sinceTheStart = await edgeLog();
  let b = "";
  let c = "";

  await test.step("1. all of clip A through the edge once; clip B; clip C half done", async () => {
    const { playlistUrl } = await wil.watch(clipA);
    const files = (await published(clipA)).map(({ key, bytes }) => ({ name: key.replace(`media/${clipA}/`, ""), bytes }));
    expect(files.map((f) => f.name)).toContain("master.m3u8");
    expect(files.filter((f) => isMedia(f.name)).length, "69 pieces and the sound's").toBeGreaterThan(69);
    for (const { name, bytes } of files) expect(await take(playlistUrl.replace(/master\.m3u8$/, name)), name).toEqual({ status: 200, bytes });

    const uploadB = await journey.upload(bench, tomas, await twelveSeconds(), "J7 clip B");
    b = uploadB.id;
    await uploadB.finished;
    await tomas.becomes(b, "ready", Date.now() + 90_000);
    const uploadC = await journey.upload(bench, tomas, await sixtySeconds(), "J7 clip C");
    c = uploadC.id;
    await uploadC.finished;
    await bench.app.openOwn(c);
  });
  const { done, total } = await by(Date.now() + 90_000, "5 pieces of clip C are done", async () => {
    const steps = await tomas.stepsNow(c);
    return steps?.pieces && steps.pieces.done >= 5 && steps.pieces;
  });

  await journey.without("rustfs", "kill", async (startAgain) => {
    const killed = Date.now();
    console.log(`  storage killed with ${done} of ${total} pieces of clip C done`);
    expect(done, "clip C was in the middle").toBeLessThan(total);
    expect((await sinceTheStart.watching(b)).filter((l) => l.file !== "still.jpg"), "nobody has played clip B, so the edge hasn't got it").toEqual([]);

    const unready: string[] = [];
    let looking = true;
    const look = (async () => {
      while (looking) {
        const states = await journey.health().catch((e) => ({ "the gateway": e.name }));
        for (const [name, state] of Object.entries(states)) if (state !== "UP") unready.push(`${name} ${state} after ${Math.round((Date.now() - killed) / 1000)} s`);
        await new Promise((r) => setTimeout(r, 1000));
      }
    })();
    try {
      await test.step("2. Wil plays clip A for 30 s", async () => {
        const since = await edgeLog();
        const { at } = await his.app.play(clipA);
        await his.player.expectRunning(at + 15_000);
        await his.player.watch(30);
        await his.player.expectNoStalls("30 s without storage");
        const lines = (await since.watching(clipA)).filter((l) => isMedia(l.file!));
        expect(lines.filter((l) => /^\d/.test(l.file!)).length, "30 s are 8 pieces at least").toBeGreaterThanOrEqual(8);
        expect(lines.filter((l) => l.cache !== "HIT" || l.storage !== "" || l.status >= 400), `all ${lines.length} from the edge's cache`).toEqual([]);
        expect(await isRunning("rustfs"), "storage was dead all the while").toBe(false);
      });

      await test.step("3. clip B; a new upload; clip C", async () => {
        await his.app.go("shelf");
        const { at } = await his.app.open(b);
        await expect(his.app.cantLoad()).toBeVisible({ timeout: left(at + 20_000) });
        await expect(his.app.cantLoad()).toContainText("can't be loaded right now");
        console.log(`  clip B: said so after ${((Date.now() - at) / 1000).toFixed(1)} s`);

        const before = (await tomas.ownClips()).map((clip) => clip.id);
        const answer = await bench.app.announce(await twelveSeconds(), "QA J7 never uploaded");
        console.log(`  an upload: ${answer.status} after ${answer.answeredAt - answer.at} ms`);
        expect({ status: answer.status, code: answer.body.code }).toEqual({ status: 503, code: "storage-unavailable" });
        expect(answer.answeredAt - answer.at).toBeLessThanOrEqual(8000);
        expect((await tomas.ownClips()).map((clip) => clip.id), "nothing new on My bench").toEqual(before);
        await bench.app.go("bench");
        await expect(bench.app.card(c)).toBeVisible();
        await expect(bench.page.getByText("QA J7 never uploaded")).toHaveCount(0);

        await bench.app.openOwn(c);
        const away = bench.page.getByTestId("storage-away");
        await expect(away).toBeVisible({ timeout: left(killed + 115_000) });
        await expect(away).toContainText("Storage isn't answering");
        await expect(away).toContainText(/go(es)? on/i);
        expect((await tomas.clip(c)).status, "it hasn't given up").toBe("processing");
      });
      await named(killed + 120_000);
    } finally {
      looking = false;
      await look;
    }
    expect(unready, "both services stayed ready").toEqual([]);

    await test.step("4. storage is back, 120 s after the kill", async () => {
      const started = startAgain();
      const clip = await tomas.becomes(c, "ready", started + 180_000);
      console.log(`  clip C is ready ${((Date.now() - started) / 1000).toFixed(1)} s after storage's start, with ${clip.processing!.pieces!.tries} tries`);
      await expect(bench.app.status()).toHaveAttribute("data-status", "ready", { timeout: 15_000 });
      const since = await his.player.mark();
      expect(since).toBeGreaterThan(0);
      await his.page.reload();
      await expect(his.player.video).toBeVisible();
      await his.player.press("play");
      await his.player.expectRunning(Date.now() + 15_000);
      await expect(his.app.cantLoad()).toBeHidden();
    });
  });
});
