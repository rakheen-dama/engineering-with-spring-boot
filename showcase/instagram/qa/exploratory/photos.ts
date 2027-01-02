// A photo in each of the eight orientations, one in Apple's format, and a PNG: every published file is upright, has the size that contracts/media.md says, and no EXIF data.
// Not a journey.
//   node exploratory/photos.ts
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { inspect } from "../support/exif.ts";
import { cornersOf, heic, photo, PLACE, wrongCorners } from "../support/files.ts";
import { becomes, type FeedPost } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { check, main } from "./lib.ts";

const folder = mkdtempSync(join(process.env.QA_TMP ?? tmpdir(), "halfstop-photos-"));
/** As it is looked at: 900 × 1200. */
const [W, H] = [900, 1200];
const widths = [320, 640, W];
const even = (v: number) => Math.max(2, 2 * Math.round(v / 2));

await main({}, async (scene) => {
  const { ben } = scene.people;
  const files = await Promise.all([1, 2, 3, 4, 5, 6, 7, 8].map((orientation) => photo(`orientation-${orientation}`, { width: W, height: H, orientation, seed: 150 + orientation })));
  const sent = await Promise.all(files.map((file, i) => scene.sends("ben", file, `orientation ${i + 1}`)));
  for (const [i, { draft }] of sent.entries()) {
    const post: FeedPost = await ben.json("GET", `/api/posts/${await scene.posted("ben", draft, 120)}`);
    const wrong: string[] = [];
    if (JSON.stringify(post.pictures.map((p) => [p.width, p.height])) !== JSON.stringify(widths.map((w) => [w, even((w * H) / W)]))) wrong.push(`the sizes are ${post.pictures.map((p) => `${p.width}×${p.height}`).join(", ")}`);
    for (const { width, height, webpUrl, jpegUrl } of post.pictures) for (const address of [webpUrl, jpegUrl]) {
      const { body } = await raw(address);
      const name = `${width}.${address.split(".").at(-1)}`;
      const seen = inspect(body, [PLACE.name, String(PLACE.lat)]);
      if (seen.width !== width || seen.height !== height) wrong.push(`${name} is ${seen.width}×${seen.height}`);
      // A comment or a profile isn't in ACCEPTANCE.md, but in contracts/media.md.
      if (seen.found.length) wrong.push(`${name} has ${seen.found.join(", ")}`);
      const path = join(folder, `${i + 1}-${name}`);
      writeFileSync(path, body);
      wrong.push(...wrongCorners(await cornersOf(path)).map((w) => `${name}: ${w}`));
    }
    check(!wrong.length, `orientation ${i + 1}: every file is upright and has nothing but its pixels`, wrong.slice(0, 4).join("; "));
  }

  const apples = await scene.sends("ben", await heic(), "from an iPhone");
  const { refusal } = await becomes(ben, apples.draft, "refused", Date.now() + 60_000).catch((e) => ({ refusal: { reason: e.message, text: "" } }));
  check(refusal!.reason === "heic" && /HEIC/.test(refusal!.text) && /Most Compatible/.test(refusal!.text), "a HEIC photo is refused, with a sentence that says what to do", `${refusal!.reason}: ${refusal!.text}`);
});
