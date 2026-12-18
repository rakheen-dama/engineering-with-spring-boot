import type { Request } from "@playwright/test";
import { DOOR_URL, EDGE_URL } from "../support/env";
import { TONE, twelveSeconds, upright } from "../support/files";
import { expect, test } from "../support/fixtures";
import { done, tries } from "../support/screen";
import { edgeLog, publishedPorts, storageFromHere, take } from "../support/stack";
import { isMedia } from "../support/traffic";
import { left, within } from "../support/wait";

// ACCEPTANCE.md J1. From a file to a clip that plays.

test("J1 from a file to a clip that plays", async ({ journey }) => {
  const { mara, ines, wil } = journey;
  const [bench, hers] = [await journey.device("Mara"), await journey.device("Ines")];
  const file = await twelveSeconds();
  let id = "";
  let inesAsked: string[] = [];

  await test.step("1. Mara uploads a clip of 12 s", async () => {
    const requests: Request[] = [];
    bench.page.on("request", (r) => requests.push(r));
    const door = await edgeLog();
    const upload = await journey.upload(bench, mara, file, "J1 twelve seconds", "How a test picture moves");
    id = upload.id;
    const deadline = upload.at + 60_000;

    // Ines is asked first and Mara after her: a clip that isn't ready now wasn't ready when Ines looked.
    const ready = new AbortController();
    const unseen = (async () => {
      const while_ = new Set<string>();
      while (!ready.signal.aborted) {
        const [address, shelf, page] = [await ines.call("GET", `/api/clips/${id}`), await ines.onShelf(id), await hers.app.card(id).count()];
        const { status } = await mara.clip(id);
        if (status === "ready") break;
        expect({ status: address.status(), shelf, page }, `for Ines, while the clip is ${status}`).toEqual({ status: 404, shelf: false, page: 0 });
        while_.add(status);
      }
      return [...while_];
    })();

    const filled = new Set<number>();
    try {
      await upload.finished;
      await bench.app.openOwn(id);
      await within(left(deadline) / 1000, "the page says that the clip is ready", async () => {
        filled.add(done(await bench.app.map()));
        return (await bench.app.status().getAttribute("data-status")) === "ready";
      }, 100);
    } finally {
      ready.abort();
    }
    console.log(`  ready after ${((Date.now() - upload.at) / 1000).toFixed(1)} s; pieces done as the map showed them: ${[...filled].join(", ")}`);
    const seen = await unseen;
    expect(seen.length, `Ines looked before it was ready (${seen.join(", ")})`).toBeGreaterThan(0);
    expect([...filled].some((n) => n > 0 && n < 9), "the map was seen partly filled").toBe(true);

    const cells = await bench.app.map();
    for (const quality of ["720p", "480p", "240p"]) expect(cells.filter((c) => c.quality === quality), `${quality} on the map`).toHaveLength(3);
    expect({ cells: cells.length, done: done(cells), tries: tries(cells) }).toEqual({ cells: 9, done: 9, tries: 9 });
    expect((await mara.clip(id)).processing!.pieces).toEqual({ total: 9, done: 9, tries: 9 });

    const toTheDoor = bench.traffic.parts(id).reduce((sum, p) => sum + p.bytes, 0);
    expect(toTheDoor, "the page sent the whole file to the upload address").toBe(file.bytes);
    expect((await door.parts(id)).map((p) => p.bytes).reduce((a, b) => a + b, 0), "and the door saw it").toBe(file.bytes);
    const elsewhere = requests.filter((r) => new URL(r.url()).origin !== DOOR_URL && r.method() !== "GET");
    const bytes = await Promise.all(elsewhere.map(async (r) => Number((await r.allHeaders())["content-length"] ?? 0)));
    expect(elsewhere.length, "it announced the file, asked for addresses, reported and finished").toBeGreaterThanOrEqual(4);
    expect(Math.max(...bytes), "and sent nobody else more than a few words").toBeLessThan(4096);
    expect(bytes.reduce((a, b) => a + b, 0)).toBeLessThan(16_384);
  });

  await test.step("2. Ines plays it", async () => {
    const { at } = await hers.app.play(id);
    await hers.player.expectRunning(at + 5000);
    console.log(`  the picture ran ${Date.now() - at} ms after the click`);
    const heard = await hers.player.sound();
    expect(heard.loudness, "there is sound").toBeGreaterThan(0.01);
    expect(Math.abs(heard.pitch - TONE), `and it is the clip's own tone (${heard.pitch.toFixed(0)} Hz)`).toBeLessThan(10);
    const end = await hers.player.toTheEnd();
    expect(end).toMatchObject({ muted: false });
    expect(Math.abs(end.length - 12)).toBeLessThan(0.2);
    await hers.player.expectNoStalls("the whole clip");
    inesAsked = [...new Set(hers.traffic.asked.filter((a) => a.clip === id && isMedia(a.file)).map((a) => a.file))];
    expect(inesAsked.length).toBeGreaterThanOrEqual(6);
  });

  await test.step("3. an altered token, none, and the upload address", async () => {
    const { playlistUrl } = await ines.watch(id);
    const piece = playlistUrl.replace(/master\.m3u8$/, "720p/00000.m4s");
    const [, token, expires] = /\/v\/([^/]+)\/(\d+)\//.exec(piece)!;
    const status = async (address: string) => (await take(address)).status;
    const altered = (token[0] === "A" ? "B" : "A") + token.slice(1);
    expect(await status(piece), "as it is, the address works").toBe(200);
    expect(await status(piece.replace(`/${token}/`, `/${altered}/`)), "another first character").toBe(403);
    expect(await status(piece.replace(`/v/${token}/${expires}/`, "/v/")), "no token").toBe(404);
    expect(await status(piece.replace(`/${token}/`, "/")), "no token, but when it expires").toBe(404);
    expect(piece.startsWith(`${EDGE_URL}/`)).toBe(true);
    expect(await status(`${DOOR_URL}/clips/media/${id}/720p/00000.m4s`), "the upload address, with GET").toBe(403);
    expect(await publishedPorts("rustfs"), "storage opens no port on this machine").toEqual([]);
    expect((await publishedPorts("edge")).length, "which the edge does").toBe(2);
    const { inside, tried } = await storageFromHere();
    console.log(`  storage from this machine: ${Object.entries(tried).map(([at, answer]) => `${at} ${answer}`).join(", ")}`);
    expect(inside.length, "storage has an address").toBeGreaterThan(0);
    expect(inside.every((s) => s === "200"), "which answers inside the network").toBe(true);
    expect([...new Set(Object.values(tried))], "and nobody answers from outside").toEqual(["no answer"]);
  });

  await test.step("4. Wil plays the same clip", async () => {
    const his = await journey.device("Wil");
    const since = await edgeLog();
    const { at } = await his.app.play(id);
    await his.player.expectRunning(at + 10_000);
    await his.player.toTheEnd();
    const asked = new Set(his.traffic.asked.filter((a) => a.clip === id).map((a) => a.file));
    // His player may have chosen another quality here and there; what it left out is asked for with his address.
    const { playlistUrl } = await wil.watch(id);
    const leftOut = inesAsked.filter((f) => !asked.has(f));
    for (const name of leftOut) expect((await take(playlistUrl.replace(/master\.m3u8$/, name))).status, name).toBe(200);
    console.log(`  of Ines's ${inesAsked.length} pieces, Wil's player asked for ${inesAsked.length - leftOut.length}`);
    const lines = (await since.watching(id)).filter((l) => inesAsked.includes(l.file!));
    expect(new Set(lines.map((l) => l.file)).size, "the edge was asked for every one").toBe(inesAsked.length);
    expect(lines.filter((l) => l.cache !== "HIT" || l.storage !== ""), "each came from its cache, without asking storage").toEqual([]);
  });

  await test.step("5. Mara uploads an upright clip of 8 s", async () => {
    const { id: tall, at } = await journey.upload(bench, mara, await upright(), "J1 upright");
    const deadline = at + 60_000;
    await mara.becomes(tall, "ready", deadline);
    await bench.app.go("shelf");
    await bench.app.play(tall);
    const now = await bench.player.expectRunning(deadline);
    console.log(`  playing ${((Date.now() - at) / 1000).toFixed(1)} s after the upload began`);
    expect(now.height, `upright: ${now.width}x${now.height}`).toBeGreaterThan(now.width);
    expect(Math.abs(now.width / now.height - 720 / 1280), "with the source's proportions").toBeLessThan(0.01);
    const [picture, page] = [await bench.player.edges(), await bench.player.edgesOnThePage()];
    for (const [where, brightness] of Object.entries({ ...picture, ...Object.fromEntries(Object.entries(page).map(([k, v]) => [`${k} on the page`, v])) }))
      expect(brightness, `no bar beside the white edge: ${where}`).toBeGreaterThan(180);
    const { qualities } = await mara.watch(tall);
    expect(qualities[0]).toMatchObject({ width: 720, height: 1280 });
  });
});
