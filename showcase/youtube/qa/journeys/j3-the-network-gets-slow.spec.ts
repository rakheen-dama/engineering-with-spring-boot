import { expect, test } from "../support/fixtures";
import { fallsAndRises } from "../support/screen";
import { edgeLog } from "../support/stack";
import { pieceOf } from "../support/traffic";
import { by, named } from "../support/wait";

// ACCEPTANCE.md J3. The network gets slow; the picture gets coarser, and never stops.

test("J3 the network gets slow; the picture gets coarser, and never stops", async ({ journey }) => {
  test.setTimeout(8 * 60_000);
  const clip = await journey.clipA();
  const { page, app, player, traffic } = await journey.device("Ines");
  const since = await edgeLog();
  let drop = 0;

  await test.step("1 and 2. 20 Mbit/s, and 1.2 as soon as 15 s are buffered", async () => {
    await traffic.limit(20);
    const { at } = await app.play(clip);
    const trail = by(at + 10_000, "the trail shows 720p", async () => (await app.trail()).some((s) => s.quality === "720p"), 100);
    await by(at + 30_000, "15 s are buffered", async () => (await player.now()).ahead >= 15, 50);
    await traffic.limit(1.2);
    drop = Date.now();
    const then = await player.now();
    await trail;

    await named(drop + 30_000);
    const now = await player.now();
    const [wall, clipClock] = [(now.at - then.at) / 1000, now.time - then.time];
    console.log(`  dropped ${((drop - at) / 1000).toFixed(1)} s after the start; in ${wall.toFixed(1)} s the clip went on by ${clipClock.toFixed(1)} s, ${now.ahead.toFixed(1)} s ahead`);
    expect(Math.abs(clipClock - wall), "the clip's clock kept pace").toBeLessThanOrEqual(2);
    await player.expectNoStalls("up to second 30");
  });

  await test.step("3. back to 20 Mbit/s at second 30", async () => {
    await traffic.limit(20);
    const back = Date.now();
    const pieces = () => traffic.pieces(clip);
    const after = (ms: number) => ((ms - drop) / 1000).toFixed(1);
    const slow = pieces().filter((p) => p.at > drop && p.at < back);
    console.log(`  asked for after the drop: ${slow.map((p) => `${p.file} at ${after(p.at)}`).join(", ")}`);
    const late = slow.filter((p) => p.at > drop + 15_000);
    expect(late.length, "pieces were asked for later than 15 s after the drop").toBeGreaterThan(0);
    expect(late.filter((p) => p.quality !== "240p").map((p) => `${p.file} at ${after(p.at)} s`), "all of them 240p").toEqual([]);

    const better = await by(back + 20_000, "a piece of 480p or 720p is asked for", () => pieces().find((p) => p.at > back && p.quality !== "240p"), 100);
    console.log(`  ${better.file} ${((better.at - back) / 1000).toFixed(1)} s after the return`);
    const end = await player.toTheEnd();
    expect(Math.abs(end.length - 90)).toBeLessThan(0.5);
    await player.expectNoStalls("the whole clip");
  });

  await test.step("3, still: the trail, beside what the edge was asked for", async () => {
    const trail = await app.trail();
    const qualities = trail.map((s) => s.quality).filter((q, i, all) => q !== all[i - 1]);
    console.log(`  the trail: ${trail.map((s) => `${s.quality} ${s.from.toFixed(0)}-${s.to.toFixed(0)}`).join(", ")}`);
    expect(fallsAndRises(qualities), `falls from 720p to 240p and rises again: ${qualities.join(", ")}`).toBe(true);
    // What was on the screen, by the size of every picture that got there: the browser says it, not the page. Where two qualities
    // of one piece were fetched, only this tells which of them was shown.
    const { qualities: sizes } = await journey.ines.watch(clip);
    const pictures = (await player.pictures()).map((p) => ({ ...p, quality: sizes.find((q) => q.width === p.width && q.height === p.height)?.name }));
    console.log(`  on the screen: ${pictures.map((p) => `${p.quality} ${p.from.toFixed(1)}-${p.to.toFixed(1)}`).join(", ")}`);
    const onScreen = (at: number) => pictures.find((p) => p.from <= at && p.to >= at)?.quality;
    const inTrail = (at: number) => trail.find((s) => s.from <= at && s.to > at)?.quality;
    const switches = pictures.slice(1).map((p) => p.from);
    for (let at = 0.5; at < 89.5; at += 0.5) {
      if (switches.some((s) => Math.abs(s - at) < 0.5)) continue; // the page looks a few times a second
      expect(inTrail(at), `at ${at} s the screen showed ${onScreen(at)}`).toBe(onScreen(at));
    }
    const asked = new Map<number, Set<string>>();
    for (const line of await since.watching(clip)) {
      const piece = pieceOf(line.file!);
      if (piece && line.status === 200) asked.set(piece.index, (asked.get(piece.index) ?? new Set()).add(piece.quality));
    }
    const twice = [...asked].filter(([, fetched]) => fetched.size > 1);
    console.log(`  fetched in two qualities: ${twice.map(([index, fetched]) => `piece ${index} (${[...fetched].join(" and ")}, shown ${onScreen(index * 4 + 2)})`).join(", ") || "none"}`);
    for (let index = 0; index < 23; index++) {
      const middle = index === 22 ? 89 : index * 4 + 2;
      expect([...(asked.get(index) ?? [])], `piece ${index}: the screen showed ${onScreen(middle)}`).toContain(onScreen(middle));
    }
    await page.getByTestId("quality-trail").screenshot({ path: test.info().outputPath("the-trail.png") });
  });
});
