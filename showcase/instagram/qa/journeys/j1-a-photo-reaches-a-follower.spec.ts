import { readFileSync } from "node:fs";
import { EDGE_URL } from "../support/env";
import { inspect } from "../support/exif";
import { bigPhoto, PART, partsOf, PLACE, probe } from "../support/files";
import { expect, test, took } from "../support/fixtures";
import type { FeedPost } from "../support/posting";
import { raw } from "../support/raw";
import { published } from "../support/storage";
import { by } from "../support/wait";

// ACCEPTANCE.md J1. A photo reaches a follower.

test("J1 a photo reaches a follower", async ({ journey }) => {
  const file = await bigPhoto();
  expect(await probe(file.path), "setup: 4000 × 3000 as stored").toMatchObject({ width: 4000, height: 3000 });
  await journey.begins({ ana: ["ben"] });
  const [ana, ben] = [await journey.person("ana"), await journey.person("ben")];
  const caption = journey.caption("Evening at the harbour");
  let id = "", draft = "";

  await test.step("1. Ben posts a photo that is stored lying on its side, with GPS data", async () => {
    const sent = await ben.posts(file, caption);
    draft = sent.draft;
    const why = "within 15 s it tops Ana's feed, with its caption";
    const top = await ana.app.shows(sent.at + 15_000, why, (posts) => posts[0]?.caption === caption && posts[0]);
    expect(top.author).toBe("ben");
    id = top.id;
    const img = ana.app.post(id).getByTestId("picture");
    const picture = await ana.app.picture(img, sent.at + 15_000, "within 15 s its picture is there");
    expect(picture.height, "upright: taller than wide").toBeGreaterThan(picture.width);
    // A preview may still fade into the picture.
    let wrong: string[] = [];
    await by(sent.at + 15_000, "within 15 s it is upright: the right corner at the top left", async () => (wrong = await ana.app.notUpright(img)).length === 0, 100).catch((e) => {
      throw new Error(`${e.message}: ${wrong.join("; ")}`);
    });
    took("J1.1 a photo on top of Ana's feed", sent.at, 15, ana);
  });

  await test.step("1. the page sent the file's bytes to the upload address only", async () => {
    const sent = await ben.traffic.bodies();
    const parts = sent.filter((b) => b.draft === draft && b.method === "PUT" && b.to === "door");
    const sizes = Array.from({ length: partsOf(file.bytes) }, (_, i) => Math.min(PART, file.bytes - i * PART));
    expect(parts.map((p) => [p.part, p.bytes]).sort(), "all of the file went there").toEqual(sizes.map((bytes, i) => [i + 1, bytes]));
    const others = sent.filter((b) => !parts.includes(b));
    expect(others.length, "setup: what else it sent is seen, too: at least the announcement").toBeGreaterThan(0);
    // The file has over a megabyte; what the API is told is a few hundred bytes of JSON at a time.
    expect(others.filter((b) => b.bytes > 2000).map((b) => `${b.method} ${b.address}: ${b.bytes} bytes`), "nothing of it went anywhere else").toEqual([]);
    expect(others.reduce((sum, b) => sum + b.bytes, 0), "nor in many small pieces").toBeLessThan(10_000);
    expect(await ben.traffic.unseen(), "setup: no worker that several pages share: what one sends isn't seen").toEqual([]);
  });
  await ana.close();

  await test.step("2. a phone fetches a smaller file than a desktop, and Cleo gets hers from the edge's cache", async () => {
    /** Opens the post in a new context: which file is shown, and what was fetched for it. */
    const looks = async (who: "ana" | "cleo", width: number) => {
      const somebody = await journey.person(who, `/posts/${id}`, { size: { width, height: 844 } });
      const at = Date.now();
      const { src } = await somebody.app.picture(somebody.page.getByTestId("picture").first(), at + 15_000, `${who} sees the picture, ${width} wide`);
      expect(await somebody.page.evaluate(() => [innerWidth, devicePixelRatio])).toEqual([width, 1]);
      const fetched = await by(at + 15_000, "it was fetched whole", () => {
        const all = somebody.traffic.pictures(draft);
        return all.length > 0 && all.every((a) => a.got > 0 || a.failed) && all;
      });
      await somebody.close();
      const shown = fetched.find((a) => src.endsWith(`/${a.file}`))!;
      expect(shown, `the file that is shown, ${src}, was fetched`).toBeDefined();
      console.log(`  ${who}, ${width} wide: ${fetched.map((a) => `${a.file}, ${a.got} bytes, ${a.cache}`).join("; ")}`);
      return { shown, bytes: fetched.reduce((sum, a) => sum + a.got, 0) };
    };
    const phone = await looks("ana", 390);
    const desktop = await looks("ana", 1280);
    expect(phone.shown.got, "the phone's file is smaller").toBeLessThan(desktop.shown.got);
    expect(phone.bytes, "and it fetched no larger one beside it").toBeLessThan(desktop.shown.got);

    const cleos = await looks("cleo", 1280);
    expect(cleos.shown.file, "the same width, the same file").toBe(desktop.shown.file);
    expect(cleos.shown.local, "she asked the edge, not her own browser's cache").toBe(false);
    expect(cleos.shown.cache, "X-Cache-Status").toBe("HIT");
  });

  // Last, because looking at a file puts it into the edge's cache.
  await test.step("1. no published file holds EXIF or GPS data", async () => {
    const secrets = [PLACE.name, String(PLACE.lat)];
    const source = inspect(readFileSync(file.path), secrets);
    expect(source.found, "setup: the file that was posted does").toEqual(expect.arrayContaining(["EXIF", "GPS", "XMP"]));

    const post = await ben.person.json<FeedPost>("GET", `/api/posts/${id}`);
    expect(post.pictures.map((p) => p.width), "every width").toEqual([320, 640, 1080]);
    // Every file that storage has of it, whether the API names it or not.
    const files = (await published(draft)).map((name) => name.split("/").at(-1)!);
    const [caches, hold, seen]: [unknown[], string[], Record<string, string>] = [[], [], {}];
    for (const name of files) {
      const { status, headers, body } = await raw(`${EDGE_URL}/media/${draft}/${name}`);
      expect(status, `${name} at the edge`).toBe(200);
      caches.push(headers["x-cache-status"]);
      const { format, width, height, found } = inspect(body, secrets);
      seen[name] = `${format} ${width}x${height}`;
      const bad = found.filter((f) => ["EXIF", "GPS", "XMP"].includes(f));
      if (bad.length) hold.push(`${name} holds ${bad.join(", ")}`);
    }
    expect(hold, "beside its pixels").toEqual([]);
    expect(seen, "these files are published, and no others").toEqual(Object.fromEntries(post.pictures.flatMap(({ width, height, webpUrl, jpegUrl }) =>
      ([[webpUrl, "webp"], [jpegUrl, "jpeg"]] as const).map(([address, format]) => [address.split(`/media/${draft}/`)[1], `${format} ${width}x${height}`]))));
    expect(files, "a WebP and a JPEG of each").toHaveLength(6);
    expect(caches, "setup: the edge also says when it had no copy: nobody had asked for the JPEGs").toContain("MISS");
  });
});
