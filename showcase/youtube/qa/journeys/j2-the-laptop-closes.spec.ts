import { DOOR_URL } from "../support/env";
import { fortyMegabytes } from "../support/files";
import { expect, test } from "../support/fixtures";
import { edgeLog, reportedParts, resultOf, staysTheOnlyRun, theOnlyRun } from "../support/stack";
import { within } from "../support/wait";

// ACCEPTANCE.md J2. The laptop closes halfway through an upload.

test("J2 the laptop closes halfway through an upload", async ({ journey }) => {
  const { mara, tomas } = journey;
  const { right, other } = await fortyMegabytes();
  const address = { fingerprint: right.fingerprint, parts: [5] };
  let id = "";

  await test.step("1. four of eight parts arrive, the report of the fourth is lost, the laptop closes", async () => {
    const laptop = await journey.device("Mara");
    // The parts after the fourth set out only once it has arrived, over a slow connection: at the cut they are half way to the
    // door. The report of part 4 gets no answer.
    let lost = 0;
    let setOut = () => {};
    const fourIsThere = new Promise<void>((go) => (setOut = go));
    await laptop.page.route((url) => url.origin === DOOR_URL && Number(url.searchParams.get("partNumber")) > 4, async (route) => {
      await fourIsThere;
      await route.continue().catch(() => {});
    });
    const door = await edgeLog();
    await laptop.page.route(/\/api\/uploads\/[^/]+\/parts\/4$/, async (route) => {
      lost++;
      await route.abort("connectionreset");
    });
    id = (await journey.upload(laptop, mara, right, "J2 forty megabytes")).id;
    await within(60, "parts 1 to 4 have arrived, 1 to 3 are reported, and the report of 4 is lost", async () => {
      const arrived = laptop.traffic.parts(id).filter((p) => p.status === 200).map((p) => p.part);
      return [1, 2, 3, 4].every((n) => arrived.includes(n)) && lost > 0 && (await reportedParts(id)).length === 3;
    });
    await laptop.traffic.limit(4); // 5 MiB take 10 s
    setOut();
    const underWay = () => laptop.traffic.parts(id).filter((p) => p.part > 4 && p.bytes > 0);
    await within(10, "more parts are on their way", () => underWay().length > 0);
    await laptop.page.waitForTimeout(1500); // some of their bytes have left; ten seconds would be all of them
    expect(underWay().filter((p) => p.status !== undefined), "and none is there yet").toEqual([]);
    await laptop.page.context().setOffline(true);
    await laptop.close();
    expect(laptop.isOpen).toBe(false);
    const cut = await within(15, "the door has seen a part break off", async () => {
      const halves = (await door.parts(id)).filter((p) => Number(p.part) > 4);
      return halves.length > 0 && halves;
    });
    console.log(`  broke off on their way: ${cut.map((p) => `part ${p.part} (${p.status})`).join(", ")}`);
    expect(cut.filter((p) => p.status === 200), "none of them arrived").toEqual([]);
    expect(await reportedParts(id), "video-service has heard of three").toEqual([1, 2, 3]);
    expect((await mara.get(`/api/uploads/${id}`)).stored, "and storage has four").toEqual([1, 2, 3, 4]);
  });

  const since = await edgeLog();
  const next = await journey.device("Mara");
  const sent = async () => (await since.parts(id)).map((p) => `${p.part}: ${p.status}`);

  await test.step("1, still: it is on My bench as unfinished", async () => {
    await next.app.go("bench");
    await expect(next.app.statusOnBench(id)).toHaveAttribute("data-status", "unfinished");
    await expect(next.app.card(id)).toContainText(/unfinished/i);
    expect((await mara.call("POST", `/api/uploads/${id}/addresses`, address)).status(), "Mara may have its addresses").toBe(200);
    await tomas.refused("POST", `/api/uploads/${id}/addresses`, 404, "not-found", address);
  });

  await test.step("2. another file of the same size", async () => {
    await next.app.go("upload");
    await next.app.goOnWith(id, other);
    const said = next.page.getByTestId("not-the-same-file");
    await expect(said).toBeVisible();
    await expect(said).toContainText("That isn't the same file.");
    expect(next.traffic.parts(id), "nothing is sent by the page").toEqual([]);
    expect(await sent(), "or seen at the door").toEqual([]);
  });

  await test.step("3. the right file", async () => {
    const finished = next.app.finished();
    await next.app.goOnWith(id, right);
    await expect(next.page.getByText("4 of 8 parts are already here.")).toBeVisible();
    await finished;
    expect((await sent()).sort(), "exactly parts 5 to 8, and nothing of the other file").toEqual(["5: 200", "6: 200", "7: 200", "8: 200"]);
    const last = Math.max(...next.traffic.parts(id).map((p) => p.answeredAt!));
    const clip = await mara.becomes(id, "ready", last + 60_000);
    console.log(`  ready ${((Date.now() - last) / 1000).toFixed(1)} s after the last part`);
    expect(Math.abs(clip.lengthSeconds! - right.seconds), `as long as the original: ${clip.lengthSeconds} s`).toBeLessThan(0.1);
  });

  let finishedAgain = 0;
  await test.step("4. finishing again, twice", async () => {
    for (const time of ["once", "twice"]) expect((await mara.call("POST", `/api/uploads/${id}/finish`)).status(), time).toBe(202);
    finishedAgain = Date.now();
    // The clip is ready a moment before its run ends: the run still has to take its work files away.
    const run = await within(15, "the run has ended", async () => {
      const only = await theOnlyRun(id);
      return only.status !== "running" && only;
    });
    expect(await resultOf(id, run)).toEqual({ outcome: "published" });
  });

  await test.step("5. Tomas asks for that upload's addresses", async () => {
    await tomas.refused("POST", `/api/uploads/${id}/addresses`, 404, "not-found", address);
    await mara.refused("POST", `/api/uploads/${id}/addresses`, 409, "upload-finished", address);
  });

  await test.step("4, still: one run, also when a second one would have shown", async () => {
    await staysTheOnlyRun(id, finishedAgain);
  });
});
