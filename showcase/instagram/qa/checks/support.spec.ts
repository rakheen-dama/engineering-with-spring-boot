import { execFileSync } from "node:child_process";
import { appendFileSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { expect, test } from "@playwright/test";
import { launchChrome } from "../support/chrome";
import { errorsOf } from "../support/console";
import { exif, inspect, xmp } from "../support/exif";
import { bigPhoto, cornersOf, CORNERS, fingerprint, fortyMegabytes, heic, hugePhoto, MIB, partsOf, photo, PLACE, probe, textAsPhoto, threeMinutes, video, wrongCorners } from "../support/files";
import { cameBack, container, SERVICES, SETUP, unwell, type Container } from "../support/infra";
import { Halfstop, says, TEXT } from "../support/screen";
import { samplesAreOver } from "../support/samples";
import { Traffic } from "../support/traffic";
import { by, left } from "../support/wait";
import { History, playing } from "../support/watching";

// What the checks of the journeys are made of: that each says yes to what is right and no to what isn't.

const folder = mkdtempSync(join(tmpdir(), "halfstop-qa-"));
const contract = (name: string) => JSON.parse(readFileSync(new URL(`../../contracts/${name}`, import.meta.url), "utf8"));

test("the files are what ACCEPTANCE.md says", async () => {
  const big = await bigPhoto();
  expect(await probe(big.path)).toMatchObject({ width: 4000, height: 3000, codec: "mjpeg" });
  expect(big.bytes).toBeLessThan(8 * MIB);
  const forty = await fortyMegabytes("j3-forty", 31);
  expect([forty.bytes, partsOf(forty.bytes)]).toEqual([40_000_000, 8]);
  execFileSync("ffmpeg", ["-v", "error", "-nostdin", "-xerror", "-i", forty.path, "-f", "null", "-"]); // a reader gets through it, padding and all
  for (const [name, seed] of [["j2-sixty", 21], ["j7-sixty", 71]] as const) expect(await probe((await video(name, 60, seed)).path)).toEqual({ seconds: 60, width: 1280, height: 720, rate: "25/1", codec: "h264", sound: "aac" });
  const long = await threeMinutes();
  expect([(await probe(long.path)).seconds, long.bytes < 100 * MIB]).toEqual([180, true]);
  expect((await probe((await textAsPhoto()).path)).width, "ffprobe believes the name, and finds no picture").toBe(0);
  const apple = await heic();
  expect(readFileSync(apple.path).toString("latin1", 4, 12)).toMatch(/^ftyp(heic|heix|mif1)/);
});

test("a photo of 20,000 × 20,000 pixels is a real PNG, far below 8 MB", async () => {
  const huge = await hugePhoto();
  const bytes = readFileSync(huge.path);
  expect([bytes.readUInt32BE(16), bytes.readUInt32BE(20), huge.bytes < MIB]).toEqual([20_000, 20_000, true]);
  // The same recipe in a size that ffmpeg takes: a reader gets all of it.
  const small = await hugePhoto(2000);
  const grey = execFileSync("ffmpeg", ["-v", "error", "-nostdin", "-xerror", "-i", small.path, "-pix_fmt", "gray", "-f", "rawvideo", "-"], { maxBuffer: 16 * MIB });
  expect([grey.length, grey.every((v) => v === 0x66)]).toEqual([4_000_000, true]);
});

test("the fingerprint is the one of contracts/vectors/fingerprint.json", () => {
  for (const { sizeBytes, fingerprint: expected } of contract("vectors/fingerprint.json").cases) {
    const path = join(folder, String(sizeBytes));
    writeFileSync(path, Buffer.from(Array.from({ length: sizeBytes }, (_, i) => (i * 31 + Math.floor(i / 65536)) % 251)));
    expect(fingerprint(path), `${sizeBytes} bytes`).toBe(expected);
  }
});

test("EXIF, GPS and XMP data are found where they are, and only there", async () => {
  const clean = readFileSync((await photo("check-clean", { metadata: false })).path);
  const withAll = readFileSync((await photo("check-exif", { orientation: 6 })).path);
  const secrets = [PLACE.name, String(PLACE.lat)];
  const notes = (found: string[]) => found.filter((f) => f !== "comment"); // ffmpeg signs its JPEGs
  expect(notes(inspect(clean, secrets).found)).toEqual([]);
  expect(notes(inspect(withAll, secrets).found).sort()).toEqual(["EXIF", "GPS", "XMP"]);
  const into = (...segments: Buffer[]) => Buffer.concat([clean.subarray(0, 2), ...segments, clean.subarray(2)]);
  expect(notes(inspect(into(exif(1, PLACE))).found), "GPS is found without knowing the place").toEqual(["EXIF", "GPS"]);
  expect(notes(inspect(into(xmp(PLACE))).found)).toEqual(["XMP"]);
  expect(notes(inspect(Buffer.concat([clean, Buffer.from(PLACE.name)]), secrets).found), "anywhere in the file").toEqual(["GPS"]);

  writeFileSync(join(folder, "clean.jpg"), clean);
  execFileSync("cwebp", ["-quiet", join(folder, "clean.jpg"), "-o", join(folder, "clean.webp")]);
  const webp = readFileSync(join(folder, "clean.webp"));
  expect(inspect(webp, secrets)).toEqual({ format: "webp", width: 1200, height: 900, found: [] });
  writeFileSync(join(folder, "exif.jpg"), withAll);
  execFileSync("cwebp", ["-quiet", "-metadata", "all", join(folder, "exif.jpg"), "-o", join(folder, "exif.webp")]);
  expect(inspect(readFileSync(join(folder, "exif.webp")), secrets).found.sort(), "as cwebp keeps them").toEqual(["EXIF", "GPS", "XMP"]);

  for (const nothing of ["", "<html>404</html>"]) expect(() => inspect(Buffer.from(nothing)), "no picture is no clean picture").toThrow("neither a JPEG nor a WebP");
  expect(() => inspect(webp.subarray(0, 200))).toThrow("cut off");
});

test("all eight orientations are upright in Chrome, and a file that is turned is noticed", async ({ page }) => {
  const app = new Halfstop(page);
  for (const orientation of [1, 2, 3, 4, 5, 6, 7, 8]) {
    const { path } = await photo(`check-${orientation}`, { width: 600, height: 800, orientation, seed: orientation });
    await page.setContent(`<img data-testid="picture" style="width:300px" src="data:image/jpeg;base64,${readFileSync(path).toString("base64")}">`);
    const img = page.getByTestId("picture");
    await expect.poll(() => img.evaluate((e: HTMLImageElement) => [e.naturalWidth, e.naturalHeight]), `orientation ${orientation}`).toEqual([600, 800]);
    expect(await app.notUpright(img), `orientation ${orientation}`).toEqual([]);
    // Without its EXIF data it is as it is stored: upright for the first only.
    await img.evaluate((e) => (e.style.imageOrientation = "none"));
    expect((await app.notUpright(img)).length > 0, `orientation ${orientation}, not turned`).toBe(orientation !== 1);
    expect(wrongCorners(await cornersOf(path)).length > 0, "and ffmpeg sees the same").toBe(orientation !== 1);
  }
  // Inside a box of another shape the corners are where the picture is, not where the box is.
  for (const fit of ["contain", "cover"]) {
    await page.setContent(`<img data-testid="picture" style="width:600px;height:500px;object-fit:${fit}" src="data:image/jpeg;base64,${readFileSync((await photo("check-1", { width: 600, height: 800, seed: 1 })).path).toString("base64")}">`);
    await expect.poll(() => page.getByTestId("picture").evaluate((e: HTMLImageElement) => e.naturalWidth)).toBe(600);
    expect(await app.notUpright(page.getByTestId("picture")), fit).toEqual([]);
  }
  expect(wrongCorners(CORNERS)).toEqual([]);
});

const ids = ["01a2d5ac-0000-7000-8000-000000000001", "01a2d5ad-0000-7000-8000-000000000002", "01a2d5ae-0000-7000-8000-000000000003"];

test("what a feed showed at every moment: twice, out of order, and somebody who was there for a moment only", async ({ page, context }) => {
  const history = await History.of(context);
  const server = createServer((_, response) => response.writeHead(200, { "Content-Type": "text/html" }).end('<p data-testid="posts-count">3</p><div data-testid="feed"></div>')).listen(0, "127.0.0.1");
  await new Promise((ok) => server.once("listening", ok));
  try {
    await page.goto(`http://127.0.0.1:${(server.address() as AddressInfo).port}/`);
    const shows = async (posts: [string, string][]) => {
      await page.getByTestId("feed").evaluate((feed, all) => (feed.innerHTML = all.map(([id, author]) => `<p data-testid="post-${id}" data-author="${author}">x<b data-testid="posts-count"></b></p>`).join("")), posts);
      await page.evaluate(() => new Promise((ok) => setTimeout(ok)));
      return Date.now();
    };
    await shows([[ids[1], "ben"], [ids[0], "dan"]]);
    await expect.poll(() => history.looks.at(-1)?.posts?.length).toBe(2);
    expect(history.disorder(0)).toEqual([]);
    expect(history.of("dan", Date.now()).length, "what is there now counts as since now").toBe(1);
    await shows([[ids[1], "ben"]]);
    await expect.poll(() => history.looks.at(-1)?.posts?.length).toBe(1);
    const without = Date.now() + 5;
    await page.waitForTimeout(10);
    expect(history.of("dan", without)).toEqual([]);
    // For a moment, without anybody looking.
    await page.getByTestId("feed").evaluate((feed, [id]) => {
      const before = feed.innerHTML;
      feed.insertAdjacentHTML("beforeend", `<p data-testid="post-${id}" data-author="dan">x</p>`);
      return new Promise<void>((ok) => setTimeout(() => ((feed.innerHTML = before), ok()), 5));
    }, ids);
    await expect.poll(() => history.of("dan", without).length).toBe(1);
    // Hidden by a class or a style is not shown.
    const hiding = Date.now() + 5;
    await page.waitForTimeout(10);
    await page.getByTestId("feed").evaluate((feed, [id]) => feed.insertAdjacentHTML("beforeend", `<p style="display:none" data-testid="post-${id}" data-author="dan">x</p>`), ids);
    await page.waitForTimeout(50);
    expect(history.of("dan", hiding)).toEqual([]);

    const later = Date.now() + 5;
    await page.waitForTimeout(10);
    await shows([[ids[2], "ben"], [ids[2], "ben"], [ids[0], "ben"]]);
    await expect.poll(() => history.disorder(later)).toEqual([`${ids[2]} is there twice`]);
    await shows([[ids[0], "ben"], [ids[1], "ben"]]);
    await expect.poll(() => history.disorder(later)).toContain(`${ids[1]} stands below an older one`);
    expect(history.everything(0)).toEqual(ids.toReversed());
  } finally {
    server.close();
    server.closeAllConnections();
  }
});

test("containers: one that is missing, down, unhealthy, or came back by itself", () => {
  const all: Container[] = [...SERVICES, ...SETUP].map((s) => ({ name: container(s), status: SETUP.includes(s) ? "exited" : "running", health: s === "sqs" ? "healthy" : "", restarts: 0, startedAt: "a", exit: 0 }));
  const sqs = all.findIndex((c) => c.name === container("sqs"));
  const but = (change: Partial<Container>, i = sqs) => all.with(i, { ...all[i], ...change });
  expect(unwell(all)).toEqual([]);
  expect(unwell([])).toHaveLength(SERVICES.length);
  expect(unwell(all.toSpliced(sqs, 1))).toEqual([`${container("sqs")} isn't there`]);
  for (const change of [{ status: "exited", exit: 137 }, { health: "unhealthy" }, { health: "starting" }, { status: "paused" }]) expect(unwell(but(change)), JSON.stringify(change)).toHaveLength(1);
  expect(unwell(but({ exit: 1 }, all.length - 1)), "a setup job failed").toHaveLength(1);
  expect(cameBack(all, all)).toEqual([]);
  expect(cameBack(all, but({ restarts: 1, startedAt: "b" }))[0]).toContain("crashed and came back");
  expect(cameBack(all, all.toSpliced(sqs, 1))[0]).toContain("is gone");
  expect(cameBack(all, but({ startedAt: "b" }, all.length - 1)), "a setup job that `up` made anew").toEqual([]);
});

test("the samples: no log, an old one, one that isn't over, and one that is", async () => {
  const log = join(folder, "samples.log");
  const now = Date.now();
  expect(await samplesAreOver(now, log, 1)).toBeNull();
  writeFileSync(log, "");
  expect(await samplesAreOver(Date.now() + 1000, log, 1), "from before this start").toBeNull();
  await expect(samplesAreOver(now - 1000, log, 1), "nothing in it yet").rejects.toThrow("setup: the samples are over");
  appendFileSync(log, "samples: done with the first\nsomething else\n");
  await expect(samplesAreOver(now - 1000, log, 1), "only the last line counts").rejects.toThrow("setup: the samples are over");
  const over = samplesAreOver(now - 1000, log, 5);
  appendFileSync(log, "samples: given up: 503\n");
  expect(await over).toBe("samples: given up: 503");
  for (const line of ["samples: done: 9 of 9 are posted", "samples: nothing to do: somebody has posted"]) {
    appendFileSync(log, `${line}\n`);
    expect(await samplesAreOver(now - 1000, log, 1)).toBe(line);
  }
});

test("what was sent: by the page, by a worker of its own, over a socket; and a worker that nobody hears", async ({ page }) => {
  const server = createServer((request, response) => void request.resume().on("end", () => response.writeHead(200, { "Content-Type": request.url === "/shared.js" ? "text/javascript" : "text/html" }).end(request.url === "/shared.js" ? "onconnect = () => {}" : "<p>x</p>"))).listen(0, "127.0.0.1");
  await new Promise((ok) => server.once("listening", ok));
  server.on("upgrade", (request, socket) => void socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${createHash("sha1").update(`${request.headers["sec-websocket-key"]}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest("base64")}\r\n\r\n`));
  const at = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  try {
    const traffic = await Traffic.of(page);
    await page.goto(at);
    await page.evaluate((url) => Promise.all([
      fetch(`${url}/page`, { method: "POST", body: new Blob(["x".repeat(3000)]) }), fetch(`${url}/text`, { method: "POST", body: "four" }),
      new Promise((ok) => {
        const worker = new Worker(URL.createObjectURL(new Blob([`fetch("${url}/worker", { method: "POST", body: new Blob(["x".repeat(5000)]) }).then(() => postMessage(1))`])));
        worker.onmessage = ok;
      }),
      new Promise((ok) => {
        const socket = new WebSocket(`${url.replace("http", "ws")}/socket`);
        socket.onopen = () => ok(socket.send("x".repeat(2500)));
      }),
    ]), at);
    const sizes = async () => Object.fromEntries((await traffic.bodies()).map((b) => [new URL(b.address).pathname, b.bytes]));
    await expect.poll(sizes).toEqual({ "/page": 3000, "/text": 4, "/worker": 5000, "/socket": 2500 });
    expect(await traffic.unseen()).toEqual([]);
    await page.evaluate(() => void ((window as any).kept = new SharedWorker("/shared.js")));
    await expect.poll(() => traffic.unseen()).toEqual(["shared_worker"]);
  } finally {
    server.close();
    server.closeAllConnections();
  }
});

test("somebody else in the switcher, also while an upload runs", async ({ page }) => {
  await page.setContent(`<select data-testid="switcher"><option value="ana">Ana</option><option value="ben">Ben</option></select><dialog data-testid="switch-sure"><button data-testid="switch-stay">Stay</button><button data-testid="switch-go">Go</button></dialog>
    <script>const s = document.querySelector("select"), d = document.querySelector("dialog"); s.onchange = () => { s.value = "ana"; d.showModal(); }; d.lastChild.onclick = () => { s.onchange = null; s.value = "ben"; d.close(); };</script>`);
  await new Halfstop(page).actAs("ben");
  await expect(page.getByTestId("switcher")).toHaveValue("ben");
});

test("Chrome is started again if its copy wasn't whole, and for no other reason", async () => {
  const fails = (times: number, message: string) => {
    const starts = { n: 0 };
    return { starts, chromium: { launch: async () => { if (++starts.n <= times) throw new Error(message); return "a browser"; } } as any };
  };
  const twice = fails(2, "dyld: Library not loaded: x");
  expect(await launchChrome(twice.chromium)).toBe("a browser");
  await expect(launchChrome(fails(3, "dyld: Library not loaded: x").chromium)).rejects.toThrow("Library not loaded");
  const other = fails(1, "no such channel");
  await expect(launchChrome(other.chromium)).rejects.toThrow("no such channel");
  expect([twice.starts.n, other.starts.n]).toEqual([3, 1]);
});

test("a notice is pressed once, and the post it brings is seen as soon as it is there", async ({ page }) => {
  // As the real page does it: the notice stays until the new first page is there, 250 ms later.
  await page.setContent(`<button data-testid="new-posts" data-count="1">1 new post</button><div data-testid="feed"></div><script>
    window.presses = [];
    document.querySelector("button").onclick = (e) => { presses.push(Date.now()); setTimeout(() => { e.target.remove(); document.querySelector("div").innerHTML = '<p data-testid="post-${ids[2]}" data-author="ben">x</p>'; window.there ??= Date.now(); }, 250); };
  </script>`);
  const app = new Halfstop(page);
  await app.shows(Date.now() + 5000, "the post", (posts) => posts.length > 0);
  const seen = Date.now();
  const { presses, there } = await page.evaluate(() => ({ presses: (window as any).presses as number[], there: (window as any).there as number }));
  expect(presses, "pressed once").toHaveLength(1);
  expect(seen - there, "seen without waiting for anything else").toBeLessThan(200);
  // The next one comes at once, and is another notice.
  await page.evaluate((id) => {
    document.body.insertAdjacentHTML("afterbegin", '<button data-testid="new-posts" data-count="1">1 new post</button>');
    document.querySelector("button")!.onclick = () => (document.querySelector("div")!.innerHTML = `<p data-testid="post-${id}">y</p>`);
  }, ids[1]);
  const next = Date.now();
  await app.shows(next + 5000, "the next post", (posts) => posts[0]?.id === ids[1]);
  expect(Date.now() - next, "pressed without waiting").toBeLessThan(1000);
});

test("errors in the console: the page's own against its policy are heard, the trace's isn't", async ({ page }) => {
  const server = createServer((_, response) => response.writeHead(200, { "Content-Type": "text/html", "Content-Security-Policy": "connect-src 'self'" }).end("<p>x</p>")).listen(0, "127.0.0.1");
  await new Promise((ok) => server.once("listening", ok));
  const [heard, said]: string[][] = [[], []];
  errorsOf(page, (text) => heard.push(text));
  page.on("console", (m) => said.push(m.text()));
  try {
    await page.goto(`http://127.0.0.1:${(server.address() as AddressInfo).port}/`);
    const blob = await page.evaluate(() => URL.createObjectURL(new Blob(["x"])));
    // What Playwright's recorder does.
    const cdp = await page.context().newCDPSession(page);
    const { frameTree } = await cdp.send("Page.getFrameTree");
    await cdp.send("Network.loadNetworkResource", { frameId: frameTree.frame.id, url: blob, options: { disableCache: false, includeCredentials: true } }).catch(() => {});
    await expect.poll(() => said.length, "Chrome did complain").toBe(1);
    expect(heard).toEqual([]);
    for (const address of [blob, "http://127.0.0.1:1/elsewhere"]) await page.evaluate((a) => fetch(a).catch(() => {}), address);
    await expect.poll(() => heard.filter((t) => /^Connecting to/.test(t)).map((t) => /'([^']+)'/.exec(t)![1])).toEqual([blob, "http://127.0.0.1:1/elsewhere"]);
    await page.evaluate(() => void setTimeout(() => { throw new Error("nobody catches this"); }));
    await expect.poll(() => heard.at(-1)).toContain("nobody catches this");
  } finally {
    server.close();
    server.closeAllConnections();
  }
});

test("pictures are the ones that were shown: without those Chrome dropped", async ({ page }) => {
  await page.setContent("<video></video>");
  const video = page.locator("video");
  await video.evaluate((v: HTMLVideoElement) => (v.getVideoPlaybackQuality = () => ({ totalVideoFrames: 50, droppedVideoFrames: 45 }) as VideoPlaybackQuality));
  expect((await playing(video)).pictures).toBe(5);
});

test("the texts of contracts/media.md, and no other reason's", () => {
  const media = readFileSync(new URL("../../contracts/media.md", import.meta.url), "utf8");
  const text = (reason: string, kind: string) => new RegExp(`^\\| \`${reason}\` \\| ${kind} \\| (.+) \\|$`, "m").exec(media)![1];
  const [not, large, long] = [text("not-a-photo", "photo"), text("picture-too-large", "photo"), text("too-long", "video")];
  expect([not, large, long].map((t) => [TEXT.notAPhoto, TEXT.tooLarge, TEXT.tooLong].map((r) => r.test(t)))).toEqual([[true, false, false], [false, true, false], [false, false, true]]);
  expect(says("isn't").test("isn’t")).toBe(true);
});

test("a limit that is over fails, whatever is so by then", async () => {
  expect(() => left(Date.now() - 1, "x")).toThrow("the limit was over");
  await expect(by(Date.now() + 100, "slow", async () => (await new Promise((ok) => setTimeout(ok, 200)), true))).rejects.toThrow("only after the deadline");
  expect(await by(Date.now() + 1000, "soon", () => "yes")).toBe("yes");
});
