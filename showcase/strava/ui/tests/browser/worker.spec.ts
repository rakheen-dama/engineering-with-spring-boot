import { expect, test } from "./fixtures.ts";

/** The next deployment: another worker, and a page that can be told apart. */
const second = (name: string, body: Buffer) =>
  name === "sw.js" ? Buffer.from(body.toString().replace(/const VERSION = "\w+"/, 'const VERSION = "second"')) : name === "index.html" ? Buffer.from(body.toString().replace("<title>", '<meta name="version" content="second" /><title>')) : body;

const version = () => document.querySelector("meta[name=version]")?.getAttribute("content") ?? "first";
const caches_ = () => caches.keys();

test("it keeps the page and its files, and never touches /api", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.ready();
  const kept = await page.evaluate(async () => (await Promise.all((await caches.keys()).map(async (k) => (await (await caches.open(k)).keys()).map((r) => new URL(r.url).pathname)))).flat().sort());
  expect(kept.filter((f) => !f.startsWith("/assets/"))).toEqual(["/", "/favicon.svg", "/manifest.webmanifest"]);
  expect(kept.filter((f) => f.startsWith("/assets/"))).toHaveLength(2);
  const fromWorker: string[] = [];
  page.on("response", (r) => r.fromServiceWorker() && fromWorker.push(new URL(r.url()).pathname));
  await page.goto(`${mock.origin}/feed`);
  await expect(page.getByTestId("feed-empty")).toBeVisible();
  expect(fromWorker).toContain("/feed");
  expect(fromWorker.filter((p) => p.startsWith("/api"))).toEqual([]);
  expect(mock.calls.some((c) => c.viaWorker)).toBe(false);
  // Playwright's route sees them, which is how QA loses answers.
  await page.route("**/api/friends", (route) => route.fulfill({ status: 503, contentType: "application/problem+json", body: '{"title":"x","status":503,"detail":"seen by route","code":"busy"}' }));
  await page.goto(`${mock.origin}/friends`);
  await expect(page.getByTestId("failure")).toContainText("seen by route");
  await page.unrouteAll();
  // Every screen opens without a network, and says what it can't show.
  await phone.context.setOffline(true);
  for (const [path, testId] of [["/feed", "feed-unavailable"], ["/boards", "board-says"], ["/friends", "failure"], ["/follow/ben", "follow-state"], ["/", "recorder"]]) {
    await page.goto(mock.origin + path);
    await expect(page.getByTestId(testId).first()).toBeVisible();
  }
  await expect(page.getByTestId("switcher")).toContainText("Ada");
});

test("a new version comes during a ride: the ride goes on, and the next page is the new one", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.ready();
  await phone.start();
  await phone.step(2);
  mock.file = second;
  await page.evaluate(async () => {
    const taken = new Promise((ok) => navigator.serviceWorker.addEventListener("controllerchange", ok, { once: true }));
    await (await navigator.serviceWorker.ready).update();
    await taken;
  });
  await expect(phone.recorder).toHaveAttribute("data-state", "RECORDING");
  await expect(page.getByTestId("update")).toHaveCount(0);
  await phone.step(2);
  await page.getByTestId("finish").click();
  await expect.poll(() => mock.of("ada").length).toBe(1);
  expect(mock.of("ada")[0].page.points).toBe(4);
  expect(await page.evaluate(version)).toBe("first");
  await page.getByTestId("update").getByRole("button").click();
  await expect.poll(() => page.evaluate(version).catch(() => "")).toBe("second");
  await expect(page.getByTestId("update")).toHaveCount(0);
});

test("opened offline with an old version in the cache, it works as the old one; the new one comes with the network", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.ready();
  mock.file = second;
  await phone.context.setOffline(true);
  await page.goto(mock.origin);
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  expect(await page.evaluate(version)).toBe("first");
  await phone.context.setOffline(false);
  await page.goto(`${mock.origin}/feed`);
  await expect(page.getByTestId("update")).toBeVisible();
  await page.goto(mock.origin);
  expect(await page.evaluate(version)).toBe("second");
  expect(await page.evaluate(caches_)).toHaveLength(2); // and the one before it, for a page that may still be loading
});

test("half a deployment isn't kept: a script answered with a page leaves the old version in charge", async ({ phone, mock }) => {
  const page = await phone.open();
  await phone.ready();
  const before = await page.evaluate(caches_);
  let broken = true;
  mock.file = (name, body) => (broken && name.endsWith(".js") && name.startsWith("assets/") ? { type: "text/html", body: "<div id=root></div>" } : second(name, body));
  const state = () => page.evaluate(async () => {
    const registration = await navigator.serviceWorker.ready;
    await registration.update().catch(() => {});
    const worker = registration.installing;
    if (worker) await new Promise<void>((ok) => (worker.onstatechange = () => ["redundant", "activated"].includes(worker.state) && ok()));
    return worker?.state;
  });
  expect(await state()).toBe("redundant");
  expect(await page.evaluate(caches_)).toEqual(before);
  await page.reload();
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  broken = false;
  await state();
  await expect.poll(() => page.evaluate(caches_)).toHaveLength(2);
});
