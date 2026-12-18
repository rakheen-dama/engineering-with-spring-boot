import { spawnSync } from "node:child_process";
import { readFileSync, writeFileSync } from "node:fs";
import type { ClipView } from "../support/api";
import { MIB, PART, badFiles, PLAYLIST_ADDRESS, sixtySeconds, twelveSeconds } from "../support/files";
import { expect, test } from "../support/fixtures";
import { askedByHand, published, refusedCallers, storedParts } from "../support/stack";

// ACCEPTANCE.md J8. Files that aren't what they claim.

test("J8 files that aren't what they claim", async ({ journey }) => {
  const { mara, tomas } = journey;
  const [hers, his] = [await journey.device("Mara"), await journey.device("Tomas")];
  const bad = await badFiles();
  const refusedBefore = await refusedCallers();

  await test.step("1 and 3. four bad files, and right after them a good one from Tomas", async () => {
    // Each has 60 s of its own, from the press of its button, and is watched from then on: looking at one doesn't use up another's time.
    const uploads: { id: string; refused: Promise<{ clip: ClipView; after: number }> }[] = [];
    for (const { name, file } of bad) {
      const upload = await journey.upload(hers, mara, file, `J8 ${name}`);
      const refused = mara.becomes(upload.id, "refused", upload.at + 60_000).then((clip) => ({ clip, after: Date.now() - upload.at }));
      refused.catch(() => {});
      uploads.push({ id: upload.id, refused });
      await upload.finished;
    }
    const good = await journey.upload(his, tomas, await twelveSeconds(), "J8 a good one");
    const goodIsReady = tomas.becomes(good.id, "ready", good.at + 90_000).then(() => Date.now() - good.at);
    goodIsReady.catch(() => {});

    for (const [i, { name, reason, text }] of bad.entries()) {
      const { id, refused } = uploads[i];
      const { clip, after } = await refused;
      console.log(`  ${name}: refused ${(after / 1000).toFixed(1)} s after it was sent off`);
      expect(clip.refusal, name).toEqual({ reason, text });
      await hers.app.openOwn(id);
      await expect(hers.app.status()).toHaveAttribute("data-status", "refused");
      await expect(hers.page.getByTestId("refusal"), name).toContainText(text);
      expect(await published(id), `${name} has no published files`).toEqual([]);
    }
    console.log(`  the good one is ready after ${((await goodIsReady) / 1000).toFixed(1)} s`);
    expect((await published(good.id)).length, "which the same look at storage finds").toBeGreaterThan(9);
  });

  await test.step("1, still: nobody asked video-service for the address in the playlist", async () => {
    expect(await refusedCallers(), "requests without a token").toBe(refusedBefore);
    expect(await askedByHand(PLAYLIST_ADDRESS), "the same request by hand, from the network ffmpeg is on").toBe(401);
    expect(await refusedCallers(), "is counted").toBe(refusedBefore + 1);
  });

  await test.step("2. 600 MB, and 7 MB for a part of 5 MiB", async () => {
    const before = (await mara.ownClips()).length;
    const announced = { title: "QA J8 too large", summary: "", sizeBytes: 600_000_000, fingerprint: "0".repeat(64) };
    const problem = await mara.refused("POST", "/api/uploads", 400, "invalid-request", announced);
    expect(problem.errors).toEqual([{ field: "sizeBytes", message: expect.stringContaining("500 MB") }]);
    expect((await mara.ownClips()).length).toBe(before);

    const { path, bytes, fingerprint } = await sixtySeconds();
    const { clipId } = await mara.json("POST", "/api/uploads", { title: "QA J8 one part", summary: "", sizeBytes: bytes, fingerprint });
    journey.remember(mara, clipId); // it is discarded at the end
    const [{ url }] = (await mara.json("POST", `/api/uploads/${clipId}/addresses`, { fingerprint, parts: [1] })).items;
    /** curl, because it reads the answer even when the door gives it before it has taken everything. The address goes in by stdin: it is a permission. */
    const send = (size: number) => {
      const body = test.info().outputPath(`${size}-bytes`);
      writeFileSync(body, readFileSync(path).subarray(0, size));
      const input = `url = "${url}"\nrequest = "PUT"\ndata-binary = "@${body}"\n`;
      return Number(spawnSync("curl", ["-sS", "-m", "30", "-o", "/dev/null", "-w", "%{http_code}", "-H", "Content-Type:", "-K", "-"], { input, encoding: "utf8" }).stdout);
    };
    expect(bytes, "the file has 7 MB").toBeGreaterThan(7_000_000);
    expect(send(7_000_000)).toBe(413);
    expect(await storedParts(clipId, url), "storage has no such part").toEqual([]);
    expect((await mara.get(`/api/uploads/${clipId}`)).stored).toEqual([]);
    expect(send(PART), "5 MiB to the same address go in").toBe(200);
    expect(await storedParts(clipId, url), "and are found").toEqual([{ part: 1, bytes: 5 * MIB }]);
    expect((await mara.get(`/api/uploads/${clipId}`)).stored).toEqual([1]);
  });
});
