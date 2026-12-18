import { createHash } from "node:crypto";
import { EDGE_URL } from "../support/env";
import { expect, test } from "../support/fixtures";
import { container, docker, edgeLog } from "../support/stack";

// A watching address is good for six hours. Somebody who pauses for longer plays on: the page gets a new one at the first 410.

test("the watching address expires while the clip plays", async ({ journey }) => {
  const clip = await journey.clipA();
  const { page, app, player } = await journey.device("Ines");
  const secret = (await docker(["exec", container("edge"), "printenv", "EDGE_SECRET"])).trim();

  // The page's first address is as video-service signs it, but good for 8 s only. The next ones are video-service's own.
  let given = 0;
  let expires = 0;
  await page.route(`**/api/clips/${clip}/watch`, async (route) => {
    const response = await route.fetch();
    const watch = await response.json();
    if (++given === 1) {
      expires = Math.floor(Date.now() / 1000) + 8;
      const token = createHash("md5").update(`${expires}/${clip} ${secret}`).digest("base64url");
      watch.playlistUrl = `${EDGE_URL}/v/${token}/${expires}/${clip}/master.m3u8`;
    }
    await route.fulfill({ response, json: watch });
  });
  const since = await edgeLog();
  const { at } = await app.play(clip);
  await player.expectRunning(at + 15_000);
  await player.jump(2); // wherever somebody has left off before
  const mark = await player.mark();
  await player.watch(35);
  expect(Date.now() / 1000, "it has expired long since").toBeGreaterThan(expires + 15);

  await player.expectNoStalls("across the moment it expired", mark);
  await expect(app.cantLoad()).toBeHidden();
  const lines = await since.watching(clip);
  const [refused, after] = [lines.findIndex((l) => l.status === 410), lines.findLastIndex((l) => l.status === 410)];
  console.log(`  ${lines.filter((l) => l.status === 410).length} requests answered 410, then ${lines.length - after - 1} answered ${[...new Set(lines.slice(after + 1).map((l) => l.status))]}; the page asked for an address ${given} times`);
  expect(refused, "the edge has refused the old one").toBeGreaterThanOrEqual(0);
  expect(lines.slice(after + 1).filter((l) => l.status === 200).length, "and gave the rest for the new one").toBeGreaterThan(3);
  expect(given, "asked for once more, not once a piece").toBe(2);
});
