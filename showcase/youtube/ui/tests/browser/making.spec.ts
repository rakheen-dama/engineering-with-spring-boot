import { createHash } from "node:crypto";
import type { Page } from "@playwright/test";
import type { Mock } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

const PART = 5 * 2 ** 20;
const MIB = 2 ** 20;
const filled = (bytes: number, by: number) => Buffer.alloc(bytes, by);
const file = (buffer: Buffer, name = "step.mp4") => ({ name, mimeType: "video/mp4", buffer });
const print = (b: Buffer) => createHash("sha256").update(`${b.length}\n`).update(b.subarray(0, MIB)).update(b.subarray(Math.max(0, b.length - MIB))).digest("hex");
const sent = (mock: Mock) => mock.parts.filter((p) => p.status === 200).map((p) => p.part).sort((a, b) => a - b);

async function announce(page: Page, buffer: Buffer, title = "Pulling a handle") {
  await page.getByTestId("upload-file").setInputFiles(file(buffer));
  await page.getByTestId("upload-title").fill(title);
  await page.getByTestId("upload-start").click();
}
const only = (mock: Mock) => [...mock.clips.values()][0];

test("from a file to a clip: parts straight to storage, three at a time, then the map fills", async ({ mock, as, page }) => {
  let open = 0;
  let most = 0;
  page.on("request", (r) => r.url().startsWith(mock.origins.door) && r.method() === "PUT" && (most = Math.max(most, ++open)));
  page.on("response", (r) => r.url().startsWith(mock.origins.door) && r.request().method() === "PUT" && open--);
  await as("mara", "/upload");
  await expect(page.getByTestId("limits")).toHaveText("Up to 500 MB, 10 minutes and 1920 × 1080. MP4, MOV, MKV, WebM, AVI or MPEG-TS.");
  const bytes = filled(38_000_000, 1);
  await announce(page, bytes);
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done", { timeout: 20_000 });
  expect(sent(mock)).toEqual([1, 2, 3, 4, 5, 6, 7, 8]);
  expect(mock.parts.map((p) => p.bytes).reduce((a, b) => a + b)).toBe(bytes.length);
  expect(most).toBeLessThanOrEqual(3);
  const clip = only(mock);
  expect(clip.fingerprint).toBe(print(bytes));
  expect(mock.calls.filter((c) => c.path.endsWith("/finish"))).toHaveLength(1);
  await expect(page.getByTestId("part-8")).toHaveAttribute("data-state", "sent");

  mock.pieceMs = 400;
  await page.getByRole("link", { name: "Follow it on My bench" }).click();
  await expect(page.getByTestId("clip-status")).toHaveAttribute("data-status", "processing");
  await expect.poll(() => page.locator('[data-testid^="piece-"][data-state="done"]').count(), { intervals: [100] }).toBeGreaterThan(0);
  expect(await page.locator('[data-testid^="piece-"][data-state="done"]').count()).toBeLessThan(9);
  await expect(page.getByTestId("clip-status")).toHaveAttribute("data-status", "ready", { timeout: 20_000 });
  await expect(page.locator('[data-testid^="piece-"][data-state="done"][data-tries="1"]')).toHaveCount(9);
  for (const step of ["uploaded", "checked", "cut", "transcoded", "published"]) await expect(page.getByTestId(`step-${step}`)).toHaveAttribute("data-state", "done");
  await expect(page.getByTestId("piece-720p-3")).toBeVisible();
  // Ready: nobody asks for the steps any more.
  const asked = mock.calls.length;
  await page.waitForTimeout(2500);
  expect(mock.calls.slice(asked).map((c) => c.path)).toEqual([]);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("fact-straight-to-storage")).toContainText("38.0 MB went straight to storage");
  await expect(page.getByTestId("run-link")).toHaveAttribute("href", `http://localhost:31127/namespaces/default/workflows/process-${clip.id}`);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await page.getByTestId("watch-it").click();
  await expect(page.getByTestId("player")).toBeVisible();
});

test("the limits are checked before anything is asked or sent", async ({ mock, as, page }) => {
  mock.limits.fileBytes = 2 * MIB;
  await as("mara", "/upload");
  await expect(page.getByTestId("limits")).toContainText("2 MB");
  await page.getByTestId("upload-start").click();
  await expect(page.getByTestId("file-says")).toHaveText("Choose a file first.");
  await expect(page.getByTestId("title-says")).toHaveText("Give it a title.");
  await expect(page.getByTestId("upload-file")).toBeFocused();
  await announce(page, filled(3 * MIB, 1));
  await expect(page.getByTestId("file-says")).toHaveText("This file is larger than 2 MB.");
  await page.getByTestId("upload-file").setInputFiles(file(Buffer.alloc(0)));
  await expect(page.getByTestId("file-says")).toHaveText("This file is empty.");
  expect(mock.calls.filter((c) => c.method === "POST")).toEqual([]);
});

test("the laptop closed halfway: another file is noticed, the right one sends only what is missing", async ({ mock, as, page }) => {
  const right = filled(40_000_000, 3);
  const other = filled(40_000_000, 4);
  const clip = mock.clip("mara", "Half", { status: "unfinished", sizeBytes: right.length, fingerprint: print(right) });
  for (const n of [1, 2, 3, 4]) clip.parts.set(n, { etag: "x", bytes: PART, reported: n < 4 });
  await as("mara", "/bench");
  await expect(page.getByTestId(`clip-${clip.id}`).getByTestId("clip-status")).toHaveAttribute("data-status", "unfinished");
  await page.getByRole("link", { name: "Upload", exact: true }).click();
  const row = page.getByTestId(`unfinished-${clip.id}`);
  await expect(row).toContainText("3 of 8 parts reported");
  await row.locator("input[type=file]").setInputFiles(file(other));
  await expect(row.getByTestId("not-the-same-file")).toContainText("That isn't the same file. Nothing was sent.");
  expect([mock.parts.length, mock.calls.filter((c) => c.path.endsWith("/addresses")).length]).toEqual([0, 0]);
  await row.locator("input[type=file]").setInputFiles(file(right));
  await expect(page.getByText("4 of 8 parts are already here.")).toBeVisible();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done", { timeout: 20_000 });
  expect(sent(mock)).toEqual([5, 6, 7, 8]);
  await expect(row).toHaveCount(0);
});

test("addresses run out, parts fail, reports get lost: it gets there by itself", async ({ mock, as, page }) => {
  let failed = 0;
  let lost = 0;
  let expired = false;
  mock.atTheDoor = ({ part }) => {
    if (part === 2 && failed < 2) return ++failed, failed === 1 ? 502 : "lost";
    if (part === 5 && !expired) return (expired = true), mock.expireSignatures(), 403;
    return undefined;
  };
  mock.instead = ({ path }) => (path.endsWith("/parts/4") && lost++ === 0 ? "lost" : undefined);
  await as("mara", "/upload");
  await announce(page, filled(33_000_000, 5));
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done", { timeout: 30_000 });
  expect(sent(mock)).toEqual([1, 2, 3, 4, 5, 6, 7]);
  expect([failed, lost]).toEqual([2, 1]);
  expect(mock.calls.filter((c) => c.path.endsWith("/addresses")).length).toBeGreaterThanOrEqual(2);
});

test("storage goes away in the middle: it stops, says so, and goes on from what is there", async ({ mock, as, page }) => {
  test.setTimeout(120_000);
  await as("mara", "/upload");
  mock.atTheDoor = ({ part }) => (part > 3 ? 502 : undefined);
  await announce(page, filled(33_000_000, 6));
  await expect(page.getByTestId("sending").getByTestId("storage-away")).toContainText("Storage can't be reached", { timeout: 30_000 });
  // The file is on this page, not on the list of those that were left.
  await expect(page.getByTestId(`unfinished-${only(mock).id}`)).toHaveCount(0);
  mock.atTheDoor = null;
  const before = mock.parts.length;
  await page.getByTestId("go-on").click();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done", { timeout: 20_000 });
  expect(mock.parts.slice(before).map((p) => p.part).sort()).toEqual([4, 5, 6, 7]);
});

test("storage is away from the start: nothing was uploaded, and what was typed stays", async ({ mock, as, page }) => {
  mock.down.storage = true;
  await as("mara", "/upload");
  await announce(page, filled(1000, 1), "Kept");
  await expect(page.getByTestId("storage-away")).toContainText("Storage isn't answering, nothing was uploaded.");
  await expect(page.getByTestId("upload-title")).toHaveValue("Kept");
  mock.down.storage = false;
  await page.getByTestId("upload-start").click();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done");
});

test("the answer to opening gets lost: the upload is on the list, to go on with or discard", async ({ mock, as, page }) => {
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/uploads" ? "lost" : undefined);
  await as("mara", "/upload");
  await announce(page, filled(1000, 1));
  await expect(page.getByTestId("upload-error")).toContainText("Benchreel isn't answering");
  const row = page.getByTestId(`unfinished-${only(mock).id}`);
  await expect(row).toBeVisible();
  await row.getByRole("button", { name: "Discard" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Discard" }).click();
  await expect(row).toHaveCount(0);
  expect(mock.clips.size).toBe(0);
});

const openings = (mock: Mock) => mock.calls.filter((c) => c.method === "POST" && c.path === "/api/uploads");

test("the first answer to opening is lost: pressing again goes on with the one upload there is", async ({ mock, as, page }) => {
  // With two others unfinished this one is the third, and repeating it isn't a fourth.
  for (const n of [1, 2]) mock.clip("mara", `Half ${n}`, { status: "unfinished" });
  let asked = 0;
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/uploads" && asked++ === 0 ? "lost" : undefined);
  await as("mara", "/upload");
  await announce(page, filled(1000, 1), "Once");
  await expect(page.getByTestId("upload-error")).toContainText("It won't be uploaded twice.");
  const mine = () => [...mock.clips.values()].filter((c) => c.title === "Once");
  expect(mine().map((c) => c.status), "one unfinished upload remains").toEqual(["unfinished"]);
  await expect(page.locator('[data-testid^="unfinished-"]')).toHaveCount(3);
  await page.getByTestId("upload-start").click();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done");
  expect(mine()).toHaveLength(1);
  expect(openings(mock)).toHaveLength(2);
  expect(new Set(openings(mock).map((c) => c.key)).size).toBe(1);
  expect(openings(mock)[0].key).toMatch(/^[0-9a-f-]{36}$/);
});

test("the connection breaks before the answer, and Chrome asks again by itself: one upload", async ({ mock, as, page }) => {
  let asked = 0;
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/uploads" && asked++ === 0 ? "cut" : undefined);
  await as("mara", "/upload");
  await announce(page, filled(1000, 1));
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done");
  expect(openings(mock).map((c) => c.key)).toEqual([openings(mock)[0].key, openings(mock)[0].key]);
  expect(mock.clips.size).toBe(1);
});

test("a key is for one announcement: other words, the next upload and a discarded one get their own", async ({ mock, as, page }) => {
  let lose = true;
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/uploads" && lose ? "lost" : undefined);
  await as("mara", "/upload");
  await announce(page, filled(1000, 1), "First");
  await expect(page.getByTestId("upload-error")).toBeVisible();
  await page.getByTestId("upload-title").fill("Second");
  await page.getByTestId("upload-start").click();
  await expect(page.locator('[data-testid^="unfinished-"]')).toHaveCount(2);
  lose = false;
  // "Second" is thrown away, then wanted after all.
  const second = [...mock.clips.values()].find((c) => c.title === "Second")!;
  const row = page.getByTestId(`unfinished-${second.id}`);
  await row.getByRole("button", { name: "Discard" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Discard" }).click();
  await expect(row).toHaveCount(0);
  await page.getByTestId("upload-start").click();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done");
  // The same file with the same words once more is another upload.
  await announce(page, filled(1000, 1), "Second");
  await expect.poll(() => [...mock.clips.values()].filter((c) => c.title === "Second" && c.status !== "unfinished").length).toBe(2);
  const keys = openings(mock).map((c) => `${c.body.title} ${c.status}`);
  expect(keys).toEqual(["First 0", "Second 0", "Second 404", "Second 201", "Second 201"]);
  expect(openings(mock)[1].key).toBe(openings(mock)[2].key);
  expect(new Set(openings(mock).map((c) => c.key)).size).toBe(4);
});

test("three unfinished: a fourth isn't begun", async ({ mock, as, page }) => {
  for (const n of [1, 2, 3]) mock.clip("mara", `Half ${n}`, { status: "unfinished" });
  await as("mara", "/upload");
  await expect(page.getByTestId("too-many")).toContainText("You have three unfinished uploads already");
  await expect(page.getByTestId("upload-start")).toBeDisabled();
});

test("it goes on while the maker looks elsewhere, and can be discarded on its way", async ({ mock, as, page }) => {
  mock.atTheDoor = ({ part }) => (part === 3 ? "late" : undefined);
  await as("mara", "/upload");
  await announce(page, filled(20_000_000, 7));
  await expect(page.getByTestId("part-4")).toHaveAttribute("data-state", "sent");
  await page.getByRole("link", { name: "My bench" }).click();
  await expect(page.getByTestId(`clip-${only(mock).id}`)).toBeVisible();
  await page.getByRole("link", { name: "Upload", exact: true }).click();
  await expect(page.getByTestId("part-3")).toHaveAttribute("data-state", "sending");
  await page.getByRole("button", { name: "Discard" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Discard" }).click();
  await expect(page.getByTestId("sending")).toHaveCount(0);
  expect(mock.clips.size).toBe(0);
});

for (const where of ["the list", "the clip"])
  test(`${where} on My bench notices when the upload of this page is complete`, async ({ mock, as, page }) => {
    let arrive = () => {};
    const arrived = new Promise<void>((r) => (arrive = r));
    mock.before = ({ path }) => (path.endsWith("/finish") ? arrived : undefined);
    await as("mara", "/upload");
    await announce(page, filled(1000, 1));
    await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "finishing");
    await page.getByRole("link", { name: "My bench" }).click();
    const row = page.getByTestId(`clip-${only(mock).id}`);
    await expect(row.getByTestId("clip-status")).toHaveAttribute("data-status", "unfinished");
    if (where === "the clip") {
      await row.click();
      await expect(page.getByTestId("clip-status")).toHaveAttribute("data-status", "unfinished");
      await expect(page.getByTestId("still-unfinished")).toContainText("being uploaded from this page");
    }
    const asked = mock.calls.length;
    await page.waitForTimeout(2500);
    expect(mock.calls.length, "nothing is asked again and again meanwhile").toBe(asked);
    arrive();
    await expect(page.getByTestId("clip-status")).toHaveAttribute("data-status", "ready", { timeout: 15_000 });
  });

test("while one upload is being opened no other can begin", async ({ mock, as, page }) => {
  const half = mock.clip("mara", "Half", { status: "unfinished", sizeBytes: 1000 });
  let open = () => {};
  const opened = new Promise<void>((r) => (open = r));
  mock.before = ({ method, path }) => (method === "POST" && path === "/api/uploads" ? opened : undefined);
  await as("mara", "/upload");
  await announce(page, filled(12_000_000, 1), "First");
  await expect.poll(() => openings(mock).length).toBe(1);
  await page.getByRole("link", { name: "My bench" }).click();
  await page.getByRole("link", { name: "Upload", exact: true }).click();
  await page.getByTestId("upload-file").setInputFiles(file(filled(2000, 2)));
  await page.getByTestId("upload-title").fill("Second");
  await expect(page.getByTestId("upload-start")).toBeDisabled();
  await expect(page.getByTestId(`unfinished-${half.id}`).getByRole("button", { name: "Choose the same file" })).toBeDisabled();
  open();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done", { timeout: 15_000 });
  await expect(page.getByTestId("sending")).toContainText("First");
  await expect(page.getByTestId("upload-start")).toBeEnabled();
  expect(openings(mock)).toHaveLength(1);
});

/** One part of 5 MB on a line of 12 Mbit/s, with the page's clock in the test's hands. */
async function slowly(page: Page, as: (person: string, path: string) => Promise<unknown>) {
  await page.clock.install();
  await as("mara", "/upload");
  await expect(page.getByTestId("limits")).toContainText("500 MB");
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Network.enable");
  await cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: 1_500_000 });
  await announce(page, filled(5_000_000, 8));
  await expect(page.getByTestId("part-1")).toHaveAttribute("data-state", "sending");
}

test("a slow part is left alone for as long as it moves", async ({ mock, as, page }) => {
  await slowly(page, as);
  const moved = () => page.getByTestId("sent-so-far").innerText();
  // 6 x 25 s pass in the page while bytes trickle: more than a limit on the whole would allow.
  for (let i = 0; i < 6; i++) {
    const before = await moved();
    await expect.poll(moved, { intervals: [50] }).not.toBe(before);
    await page.clock.runFor(25_000);
  }
  await expect(page.getByTestId("part-1")).toHaveAttribute("data-state", "sending");
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done", { timeout: 15_000 });
  expect(mock.parts).toEqual([expect.objectContaining({ part: 1, status: 200, bytes: 5_000_000 })]);
});

test("a part that stands still for 30 s is sent again, and the half that arrived counts for nothing", async ({ mock, as, page }) => {
  let times = 0;
  let letGo = () => {};
  const stuck = new Promise<void>((r) => (letGo = r));
  let finish = () => {};
  const mayFinish = new Promise<void>((r) => (finish = r));
  mock.standstill = () => (mock.parts.length === 0 && times++ === 0 ? stuck : undefined);
  mock.before = ({ path }) => (path.endsWith("/finish") ? mayFinish : undefined);
  await slowly(page, as);
  await expect.poll(() => times, { intervals: [20] }).toBeGreaterThan(0);
  await page.clock.runFor(31_000);
  await expect(page.getByTestId("part-1")).toHaveAttribute("data-state", "sent", { timeout: 15_000 });
  expect(mock.parts.map((p) => [p.status, p.bytes])).toEqual([[200, 5_000_000]]);
  // Only now does the door come to the end of what was given up. It must not take the place of the whole part.
  letGo();
  await expect.poll(() => mock.parts.length).toBe(2);
  expect(mock.parts[1].status).toBe(0);
  expect(only(mock).parts.get(1)!.bytes).toBe(5_000_000);
  finish();
  await expect(page.getByTestId("sending")).toHaveAttribute("data-phase", "done");
});

test("a refused file says why", async ({ mock, as, page }) => {
  const clip = mock.clip("mara", "A letter", { status: "uploaded", refusal: "not-a-video" });
  await as("mara", `/bench/${clip.id}`);
  await expect(page.getByTestId("refusal")).toContainText("This isn't a video we can read.");
  await expect(page.getByTestId("clip-status")).toHaveAttribute("data-status", "refused");
  await expect(page.getByTestId("step-checked")).toHaveAttribute("data-state", "failed");
  await expect(page.getByTestId("step-cut")).toHaveAttribute("data-state", "waiting");
});

test("processing is away: the file waits, the map keeps what it showed, and goes on by itself", async ({ mock, as, page }) => {
  mock.down.processing = true;
  mock.pieceMs = 400;
  const clip = mock.clip("mara", "Long", { status: "uploaded", media: "noise" });
  await as("mara", `/bench/${clip.id}`);
  await expect(page.getByTestId("clip-status")).toHaveText("Uploaded, waiting for processing");
  await expect(page.getByTestId("processing-away")).toContainText("Uploaded. Processing starts when it is back.");
  mock.down.processing = false;
  await expect.poll(() => page.locator('[data-testid^="piece-"][data-state="done"]').count()).toBeGreaterThan(3);
  await expect(page.getByTestId("processing-away")).toHaveCount(0);
  mock.down.processing = true;
  await expect(page.getByTestId("processing-away")).toContainText("Processing isn't answering");
  const map = () => page.locator('[data-testid^="piece-"]').evaluateAll((all) => all.map((c) => `${(c as HTMLElement).dataset.state} ${(c as HTMLElement).dataset.tries}`).join());
  const before = await map();
  await page.waitForTimeout(2500);
  expect(await map()).toBe(before);
  mock.down.processing = false;
  await expect.poll(() => page.locator('[data-testid^="piece-"][data-tries="2"]').count()).toBeGreaterThan(0);
  mock.down.storage = true;
  await expect(page.getByTestId("storage-away")).toHaveText("Storage isn't answering. This goes on by itself when it is back.");
  mock.down.storage = false;
  mock.pieceMs = 50;
  await expect(page.getByTestId("clip-status")).toHaveAttribute("data-status", "ready", { timeout: 20_000 });
  await expect(page.getByTestId("storage-away")).toHaveCount(0);
});
