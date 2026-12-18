import { expect, test } from "../support/fixtures";

// After an upgrade on kept data: what somebody was watching is still offered where they stopped, and plays.

test("a clip from before is offered where Ines left off, and plays", async ({ journey }) => {
  const { items } = await journey.ines.get("/api/positions");
  test.skip(items.length === 0, "nothing is kept from before");
  const { clip, position } = items[0];
  const { app, player } = await journey.device("Ines");
  const { since, at } = await app.play(clip.id, "pick-up");
  const started = await player.startedAt(since, at + 15_000);
  console.log(`  ${clip.title}, ready since ${clip.readyAt}: left off at ${position}, plays from ${started}`);
  expect(Math.abs(started - position)).toBeLessThan(1);
  await player.watch(6);
  await player.expectNoStalls("six seconds");
});
