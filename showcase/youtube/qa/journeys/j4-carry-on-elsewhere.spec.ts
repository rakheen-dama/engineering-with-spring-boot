import { expect, test } from "../support/fixtures";
import { savedPosition } from "../support/stack";
import { by, clock, named } from "../support/wait";

// ACCEPTANCE.md J4. Carry on on another device, even when Redis dies.

test("J4 carry on on another device, even when Redis dies", async ({ journey }) => {
  test.setTimeout(8 * 60_000);
  const { ines, wil } = journey;
  const clip = await journey.clipA();
  const [one, his] = [await journey.device("Ines"), await journey.device("Wil")];

  /** The shelf on this device offers the clip at this minute. */
  const offers = (device: typeof one, around: number, give: number, deadline: number) =>
    by(deadline, `the shelf offers ${clock(around)} (±${give} s)`, async () => {
      const at = await device.app.offered(clip);
      return at !== null && Math.abs(at - around) <= give && { at };
    }, 100);

  await test.step("1. browser 1: to 0:40, 8 s, pause", async () => {
    await one.app.play(clip);
    await one.player.jump(40);
    const { time } = await one.player.reaches(48, Date.now() + 20_000);
    await one.player.press("pause");
    expect(Math.abs(time - 48)).toBeLessThan(1);
  });

  const two = await journey.device("Ines");
  await test.step("2. browser 2: the shelf, then the clip", async () => {
    const { at } = await offers(two, 48, 3, Date.now() + 10_000);
    console.log(`  offered at ${clock(at)}`);
    const { since, at: opened } = await two.app.play(clip, "pick-up");
    expect(Math.abs((await two.player.startedAt(since, opened + 15_000)) - 48), "it starts there").toBeLessThanOrEqual(3);

    // The second answer to his page: by then it has drawn the first.
    const answered = () => his.page.waitForResponse((r) => new URL(r.url()).pathname === "/api/positions" && r.ok(), { timeout: 15_000 });
    await his.app.go("shelf");
    await answered();
    await answered();
    await expect(his.app.card(clip), "Wil's shelf is there").toBeVisible();
    await expect(his.app.pickUp(clip), "without such an offer").toHaveCount(0);
    expect((await wil.leftOff(clip)).position).toBeNull();
  });

  await test.step("3. browser 2: to 1:05, 6 s; then play in browser 1", async () => {
    await expect(one.app.carriedOn(), "nothing of the kind is said yet").toBeHidden();
    await two.player.jump(65);
    await two.player.reaches(71, Date.now() + 20_000);
    // Put down at 1:11, as a device is when somebody goes to the other one. If it played on, the shelf would rightly offer more
    // than 1:14 by the time browser 1's next report, up to 5 s after "play", has told it. And nothing would hide an old report that won.
    await two.player.press("pause");
    const pressed = Date.now();
    await one.player.click();
    await expect(one.app.carriedOn()).toBeVisible({ timeout: 8000 });
    await expect(one.app.carriedOn()).toContainText(/carried on/i);
    await one.app.go("shelf");
    const { at } = await offers(one, 71, 3, pressed + 10_000);
    console.log(`  offered at ${clock(at)}, ${((Date.now() - pressed) / 1000).toFixed(1)} s after pressing play`);
  });

  await test.step("4. browser 2: back to 0:20, 6 s, pause, 10 s", async () => {
    await two.player.jump(20);
    await two.player.press("play");
    await two.player.reaches(26, Date.now() + 20_000);
    await two.player.press("pause");
    await named(Date.now() + 10_000);
    await two.app.go("shelf");
    const { since, at } = await two.app.play(clip, "pick-up");
    expect(Math.abs((await two.player.startedAt(since, at + 15_000)) - 26), "going back counts").toBeLessThanOrEqual(3);
  });

  // 5. Browser 2 plays on (it just began), and Redis is killed at once.
  await journey.without("redis", "kill", async (startAgain) => {
    const mark = await two.player.mark();
    const killed = Date.now();

    await test.step("5. Redis is dead", async () => {
      await expect(two.app.notSaved()).toBeVisible({ timeout: 15_000 });
      await expect(two.app.notSaved()).toContainText("Your position isn't being saved");
      console.log(`  said so ${((Date.now() - killed) / 1000).toFixed(1)} s after the kill`);
      await Promise.all([
        two.player.watch(20),
        (async () => {
          // What browser 1 shows must be an answer given without Redis, not one from before.
          const answer = await one.page.waitForResponse(async (r) =>
            new URL(r.url()).pathname === "/api/positions" && r.ok() && ((await r.json()).facts ?? []).some((f: any) => f.key === "position-from-postgres"), { timeout: 15_000 });
          const item = (await answer.json()).items.find((i: any) => i.clip.id === clip);
          expect(Math.abs(item.position - 26), `Postgres has ${item.position}`).toBeLessThanOrEqual(8);
          const { at } = await offers(one, 26, 8, Date.now() + 5000);
          expect(Math.abs(at - (await savedPosition("ines", clip))!), "it is the position in the table").toBeLessThan(1.01);
        })(),
      ]);
      await two.player.expectNoStalls("since Redis died", mark);
      await expect(two.app.notSaved(), "still said").toBeVisible();
    });

    await test.step("6. Redis is back", async () => {
      startAgain();
      await two.player.watch(15);
      await expect(two.app.notSaved(), "the notice is gone").toBeHidden({ timeout: 1000 });
      expect((await ines.leftOff(clip)).facts.map((f) => f.key), "and Redis answers again").not.toContain("position-from-postgres");
      await expect(one.app.pickUp(clip)).toBeVisible();
      const { since, at } = await one.app.play(clip, "pick-up");
      await one.player.startedAt(since, at + 15_000);
      const started = (await one.player.events()).slice(since).find((e) => e.type === "playing")!;
      const now = await two.player.now();
      const there = now.time - (now.paused ? 0 : (now.at - started.at) / 1000);
      console.log(`  opened again at ${clock(started.time)}, browser 2 was at ${clock(there)}`);
      expect(Math.abs(started.time - there), "it starts where browser 2 is").toBeLessThanOrEqual(8);
      await two.player.expectNoStalls("since Redis died, to the end", mark);
    });
  });
});
