import { writeFileSync } from "node:fs";
import path from "node:path";
import { MEDIA } from "../../dev/media.ts";
import { bytes, expect, MIB, test } from "./fixtures.ts";

const jpg = (size = 2 * MIB, name = "a.jpg", seed = 1) => ({ name, mimeType: "image/jpeg", buffer: bytes(size, seed) });
const mp4 = (size: number, seed = 1) => ({ name: "a.mp4", mimeType: "video/mp4", buffer: bytes(size, seed) });
const draftOf = (row: import("@playwright/test").Locator) => row.getAttribute("data-testid").then((t) => t!.slice(6));

test("a photo: announced, sent to the door only, finished, posted", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  const sent: { to: string; bytes: number }[] = [];
  ben.page.on("request", (r) => void (r.method() !== "GET" && sent.push({ to: new URL(r.url()).origin, bytes: r.postDataBuffer()?.length ?? 0 })));
  await ben.post(jpg(7 * MIB), "  First light  ");
  await expect(ben.page).toHaveURL(/\/drafts$/);
  const row = ben.page.locator("[data-testid^=draft-][data-status]");
  await expect(row).toHaveAttribute("data-status", "posted");
  await expect(row).toHaveAttribute("data-post", mock.posts[0].id);
  expect(mock.posts.map((p) => [p.author, p.caption])).toEqual([["ben", "First light"]]);
  expect(mock.parts.map((p) => [p.part, p.bytes]).sort()).toEqual([[1, 5 * MIB], [2, 2 * MIB]]);
  expect(sent.filter((s) => s.to === mock.origins.app).every((s) => s.bytes < 1000)).toBe(true);
  await ben.by("see-post").click();
  await expect(ben.by("caption")).toHaveText("First light");
  await ben.to("My profile");
  await expect(ben.by("posts-count")).toHaveText("1");
  await expect(ben.by("grid").getByTestId(`post-${mock.posts[0].id}`)).toBeVisible();
});

test("the key: a lost answer and another press are one draft; the next post has a key of its own", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  let times = 0;
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/drafts" ? ++times === 1 ? "lost" : times === 2 ? { code: "storage-unavailable" } : undefined : undefined);
  await ben.post(jpg(), "Once");
  await expect(ben.by("post-failed")).toHaveText(/It won't be posted twice/);
  await ben.by("new-post").click();
  await expect(ben.by("storage-away")).toHaveText("Storage isn't answering. Nothing is lost, try again.");
  await ben.by("new-post").dblclick();
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(1);
  const keys = () => ben.asked((c) => c.method === "POST" && c.path === "/api/drafts").map((c) => c.key);
  expect(new Set(keys()).size).toBe(1);
  expect(keys().length).toBe(3);
  await ben.to("New post");
  await ben.post(jpg(), "Once");
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(2);
  expect(new Set(keys()).size).toBe(2);
});

test("a break: the same file goes on with only the parts that are missing; another one sends nothing", async ({ meet, mock, browser }) => {
  const file = mp4(40_000_000);
  const first = await meet("/new", "ben");
  // Four arrive; then the line is cut and the browser closed.
  mock.standstill = ({ part }) => (part > 4 ? new Promise(() => {}) : undefined);
  await first.post(file, "The crossing");
  await expect(first.page.locator("[data-testid^=part-]")).toHaveCount(8);
  await expect(first.page.locator("[data-testid^=part-][data-state=sent]")).toHaveCount(4, { timeout: 20_000 });
  expect(await first.by("part-6").getAttribute("data-state")).toBe("sending");
  expect(await first.by("part-8").getAttribute("data-state")).toBe("waiting");
  await first.page.close();
  await expect.poll(() => mock.parts.filter((p) => p.status === 200).length).toBe(4);
  mock.standstill = null;
  const arrived = mock.parts.length;

  const again = await meet("/drafts", "ben");
  const row = again.page.locator("[data-status=uploading]");
  await expect(row).toContainText("4 of 8 parts arrived");
  await again.by("go-on").setInputFiles(mp4(40_000_000, 2));
  await expect(again.by("not-the-same-file")).toBeVisible();
  await again.by("go-on").setInputFiles(mp4(39_000_000));
  await expect(again.by("not-the-same-file")).toBeVisible();
  const draft = await draftOf(row);
  await again.by("go-on").setInputFiles(file);
  await expect(again.by(`draft-${draft}`)).toHaveAttribute("data-status", "posted", { timeout: 30_000 });
  expect(mock.parts.slice(arrived).filter((p) => p.status === 200).map((p) => p.part).sort()).toEqual([5, 6, 7, 8]);
  expect(mock.posts.length).toBe(1);
  void browser;
});

test("three at a time, and a part that fails comes again by itself", async ({ meet, mock }) => {
  let now = 0;
  let most = 0;
  const failed = new Set<number>();
  mock.standstill = async () => {
    most = Math.max(most, ++now);
    await new Promise((r) => setTimeout(r, 30));
    now--;
  };
  mock.atTheDoor = ({ part }) => {
    if (![2, 5].includes(part) || failed.has(part)) return undefined;
    failed.add(part);
    return part === 2 ? 502 : "lost";
  };
  const ben = await meet("/new", "ben");
  await ben.post(mp4(33 * MIB), "Again");
  await expect(ben.page.locator("[data-status=posted]")).toBeVisible({ timeout: 30_000 });
  expect(most).toBeGreaterThan(1);
  expect(mock.parts.filter((p) => p.status === 200).map((p) => p.part).sort()).toEqual([1, 2, 3, 4, 5, 6, 7]);
});

test("storage away in the middle: nothing is lost, and Try again goes on", async ({ meet, mock }) => {
  test.slow();
  const ben = await meet("/new", "ben");
  mock.atTheDoor = ({ part }) => (part > 2 ? 502 : undefined);
  await ben.post(mp4(20 * MIB), "Patience");
  await expect(ben.by("upload-stopped")).toContainText("Storage isn't answering. Nothing is lost, try again.", { timeout: 30_000 });
  const arrived = mock.parts.filter((p) => p.status === 200).length;
  expect(arrived).toBe(2);
  mock.atTheDoor = null;
  await ben.by("try-again").click();
  await expect(ben.page.locator("[data-status=posted]")).toBeVisible({ timeout: 20_000 });
  expect(mock.parts.filter((p) => p.status === 200).length).toBe(4);
});

test("a video while it is made: its pieces, its steps in words, and processing away", async ({ meet, mock }) => {
  mock.stepMs = 600;
  const ben = await meet("/new", "ben");
  await ben.post(mp4(2 * MIB), "Market day");
  const pieces = ben.by("pieces");
  await expect(pieces).toHaveAttribute("data-total", "45");
  mock.down.processing = true;
  await expect(ben.by("draft-says")).toHaveText("Uploaded. We'll go on as soon as processing is back.");
  mock.down.processing = false;
  await expect(ben.by("draft-says")).toHaveText(/\d+ of 45 pieces are ready/);
  await ben.by("behind-the-scenes-toggle").click();
  await expect(ben.by("fact-announced")).toBeVisible();
  await expect(ben.by("fact-run").getByRole("link")).toHaveAttribute("href", /workflows\/media-[0-9a-f-]{36}$/);
  await expect(ben.page.locator("[data-status=posted]")).toBeVisible({ timeout: 20_000 });
  await expect(ben.by("fact-one-transaction")).toBeVisible();
  await expect(ben.by("fact-copied")).toBeVisible();
});

test("a photo that waits because processing is away says so too", async ({ meet, mock }) => {
  test.slow();
  mock.down.processing = true;
  const ben = await meet("/new", "ben");
  await ben.post(jpg(), "Waiting");
  await expect(ben.page.locator("[data-status=uploaded]")).toBeVisible();
  await expect(ben.by("draft-says")).toHaveText("Uploaded. We'll go on as soon as processing is back.", { timeout: 20_000 });
  mock.down.processing = false;
  await expect(ben.page.locator("[data-status=posted]")).toBeVisible();
});

test("refused: why, in plain words, and it can be discarded; the next one goes through", async ({ meet, mock }) => {
  mock.nextRefusal = "not-a-photo";
  const ben = await meet("/new", "ben");
  await ben.post({ name: "text.jpg", mimeType: "image/jpeg", buffer: Buffer.from("this is only text") }, "Text");
  await expect(ben.by("refusal")).toHaveText("This isn't a photo we can read. JPEG, PNG and WebP work, without animation.");
  await expect(ben.page.locator("[data-status=refused]")).not.toHaveAttribute("data-post");
  mock.nextRefusal = null;
  await ben.to("New post");
  await ben.post(jpg(), "Good");
  await expect(ben.page.locator("[data-status=posted]")).toBeVisible();
  await ben.by("discard").click();
  await expect(ben.page.locator("[data-status=refused]")).toHaveCount(0);
  await ben.page.reload();
  await expect(ben.page.locator("[data-status=posted]")).toBeVisible();
  await expect(ben.page.locator("[data-status=refused]")).toHaveCount(0);
});

test("discarding one on its way asks once more, and nothing more is sent", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  const held: (() => void)[] = [];
  let holds = true;
  mock.standstill = ({ part }) => (part > 1 && holds ? new Promise<void>((r) => held.push(r)) : undefined);
  const begun: string[] = [];
  ben.page.on("request", (r) => void (r.method() === "PUT" && r.url().startsWith(mock.origins.door) && begun.push(new URL(r.url()).searchParams.get("partNumber")!)));
  await ben.post(mp4(40 * MIB), "No");
  await expect(ben.by("part-1")).toHaveAttribute("data-state", "sent");
  await expect.poll(() => held.length).toBe(3);
  await ben.by("discard").click();
  await expect(ben.by("discard")).toHaveText("Discard it for good");
  await ben.by("discard").click();
  await expect(ben.by("no-drafts")).toBeVisible();
  holds = false; // the door takes everything now
  held.forEach((go) => go());
  await ben.page.waitForTimeout(1500); // longer than the pause before another try
  expect(begun.sort()).toEqual(["1", "2", "3", "4"]);
  expect(mock.parts.filter((p) => p.status === 200).map((p) => p.part)).toEqual([1]);
  expect(ben.asked((c) => c.path.endsWith("/finish")).length).toBe(0);
  await ben.page.reload();
  await expect(ben.by("no-drafts")).toBeVisible();
});

test("a double click on Discard asks, and discards nothing", async ({ meet, mock }) => {
  const draft = mock.draft("ben", { caption: "Half" });
  const ben = await meet("/drafts", "ben");
  await ben.by("discard").dblclick();
  await expect(ben.by("discard")).toHaveText("Discard it for good");
  await ben.page.waitForTimeout(300);
  expect(draft.status).toBe("uploading");
  await ben.by("discard").click();
  await expect(ben.by("no-drafts")).toBeVisible();
  expect(draft.status).toBe("discarded");
});

// ── Away from the screen ──

const finishes = (path: string) => path.endsWith("/finish");

test("the last step meets an outage: it goes on by itself, and nobody is alarmed", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  let asked = 0;
  mock.instead = ({ path }) => (finishes(path) ? [{ code: "busy" }, { code: "upstream-unavailable" }, "lost" as const][asked++] : undefined);
  await ben.post(jpg(), "Back to the feed");
  await expect(ben.page).toHaveURL(/\/drafts$/);
  await ben.to("Feed");
  const told = ben.by("unfinished-uploads");
  await expect.poll(async () => {
    expect(await told.count()).toBe(0);
    return mock.posts.length;
  }, { timeout: 20_000 }).toBe(1);
  expect(mock.parts.length).toBe(1);
});

test("only the answer to the last step got lost: Posted, and no word of a failure beside it", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  let asked = 0;
  mock.stepMs = 50; // posted before it is asked again
  mock.instead = ({ path }) => (finishes(path) && asked++ === 0 ? "lost" : undefined);
  await ben.post(jpg(), "One photo");
  const row = ben.page.locator("[data-testid^=draft-][data-status]");
  await expect.poll(async () => {
    const [status, stopped] = [await row.getAttribute("data-status"), await ben.by("upload-stopped").count()];
    expect(stopped, `with ${status}`).toBe(0);
    return status;
  }).toBe("posted");
  await expect(ben.by("see-post")).toBeVisible();
  await expect(row).not.toContainText("answer");
});

test("a long outage at the last step: My drafts says that we keep asking", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  mock.instead = ({ path }) => (finishes(path) ? { code: "storage-unavailable" } : undefined);
  await ben.post(jpg(), "Patience");
  await expect(ben.by("still-asking")).toContainText("we keep asking");
  await expect(ben.by("upload-stopped")).toHaveCount(0);
  mock.instead = null;
  await ben.page.evaluate(() => window.dispatchEvent(new Event("online")));
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(1);
});

test("an upload that can't go on is said on every screen, until it goes on", async ({ meet, mock }) => {
  test.slow();
  const ben = await meet("/new", "ben");
  mock.atTheDoor = ({ part }) => (part > 1 ? 502 : undefined);
  await ben.post(mp4(12 * MIB), "Stopped");
  await ben.to("Feed");
  const told = ben.by("unfinished-uploads");
  await expect(told).toHaveText(/An upload has stopped/, { timeout: 30_000 });
  await expect(told).toBeInViewport();
  for (const name of ["People", "New post", "My profile"]) {
    await ben.to(name);
    await expect(told).toBeInViewport();
  }
  await ben.to("My drafts");
  await expect(told).toHaveCount(0);
  mock.atTheDoor = null;
  await ben.to("Feed");
  await told.getByRole("link").click();
  await ben.by("try-again").click();
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(1, { timeout: 20_000 });
  await ben.to("Feed");
  await ben.page.waitForTimeout(1000);
  await expect(told).toHaveCount(0);
});

test("the page is closed in the middle: said at once when it is opened anew, and never while a tab is sending", async ({ meet, mock }) => {
  test.slow();
  let holds = true;
  const held: (() => void)[] = [];
  mock.standstill = ({ part }) => (part > 1 && holds ? new Promise<void>((r) => held.push(r)) : undefined);
  const file = mp4(12 * MIB);
  const first = await meet("/new", "ben");
  await first.post(file, "Closed");
  await expect(first.by("part-1")).toHaveAttribute("data-state", "sent");
  const lists = () => mock.calls.filter((c) => c.path === "/api/drafts" && c.method === "GET").length;
  const before = lists();
  const other = await first.page.context().newPage();
  await other.goto(`${mock.origins.app}/people`);
  const told = other.getByTestId("unfinished-uploads");
  await expect.poll(lists, { timeout: 30_000 }).toBeGreaterThan(before + 1); // it has looked twice
  await expect(told).toHaveCount(0);
  await first.page.close();
  const anew = await other.context().newPage();
  await anew.goto(mock.origins.app);
  await expect(anew.getByTestId("unfinished-uploads")).toBeVisible({ timeout: 3000 });
  await expect(told, "the other tab finds out too").toBeVisible({ timeout: 15_000 });
  holds = false;
  held.forEach((go) => go());
  await anew.getByTestId("unfinished-uploads").getByRole("link").click();
  await anew.getByTestId("go-on").setInputFiles(file);
  await expect(anew.locator("[data-status=posted]")).toHaveCount(1, { timeout: 20_000 });
  await expect(told).toHaveCount(0, { timeout: 15_000 });
});

test("a tab that had never heard of the draft says at once that its upload has stopped", async ({ meet, mock }) => {
  const ben = await meet("/people", "ben");
  await expect.poll(() => ben.asked((c) => c.path === "/api/drafts").length).toBe(1);
  mock.standstill = ({ part }) => (part > 1 ? new Promise(() => {}) : undefined);
  const sender = await ben.page.context().newPage();
  await sender.goto(`${mock.origins.app}/new`);
  await sender.getByTestId("new-file").setInputFiles(mp4(12 * MIB));
  await sender.getByTestId("new-post").click();
  await expect(sender.getByTestId("part-1")).toHaveAttribute("data-state", "sent");
  await ben.page.waitForTimeout(1000);
  await expect(ben.by("unfinished-uploads"), "it is being sent").toHaveCount(0);
  await sender.close();
  await expect(ben.by("unfinished-uploads")).toBeVisible({ timeout: 3000 });
});

test("an upload that was discarded isn't spoken of any more; nor is one that another device is sending", async ({ meet, mock }) => {
  const half = mock.draft("ben", { caption: "From the phone", kind: "video" });
  const ben = await meet("/", "ben");
  await ben.page.waitForTimeout(1500);
  await expect(ben.by("unfinished-uploads"), "it may be on its way").toHaveCount(0);
  await ben.page.evaluate((id) => localStorage.setItem(`halfstop.sending.${id}`, "true"), half.id);
  await ben.page.reload();
  await expect(ben.by("unfinished-uploads")).toBeVisible();
  await ben.by("unfinished-uploads").getByRole("link").click();
  await ben.by("discard").click();
  await ben.by("discard").click();
  await expect(ben.by("no-drafts")).toBeVisible();
  await ben.to("Feed");
  await ben.page.waitForTimeout(1000);
  await expect(ben.by("unfinished-uploads")).toHaveCount(0);
});

test("the post that couldn't be announced: said wherever one is, and file and caption are still there", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  let answer = () => {};
  mock.before = ({ method, path }) => (method === "POST" && path === "/api/drafts" ? new Promise((r) => (answer = r)) : undefined);
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/drafts" ? { code: "storage-unavailable" } : undefined);
  await ben.post(jpg(), "Lost words");
  await expect.poll(() => ben.asked((c) => c.method === "POST").length).toBe(1);
  await ben.to("Feed");
  answer();
  await expect(ben.by("not-posted")).toContainText("Storage isn't answering. Nothing is lost, try again.");
  await expect(ben.by("not-posted")).toBeInViewport();
  await expect(ben.page).toHaveURL(/\/$/);
  mock.before = mock.instead = null;
  await ben.by("not-posted").getByRole("link").click();
  await expect(ben.by("new-caption")).toHaveValue("Lost words");
  await expect(ben.by("storage-away")).toBeVisible();
  await expect(ben.by("not-posted")).toHaveCount(0);
  await ben.by("new-post").click();
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(1);
  expect(new Set(ben.asked((c) => c.method === "POST" && c.path === "/api/drafts").map((c) => c.key)).size).toBe(1);
});

test("a file and a caption wait while one looks elsewhere, and a post that goes well pulls nobody away", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  await ben.by("new-file").setInputFiles(jpg());
  await ben.by("new-caption").fill("A long thoughtful caption");
  await ben.to("Feed");
  await ben.to("New post");
  await expect(ben.by("new-caption")).toHaveValue("A long thoughtful caption");
  let answer = () => {};
  mock.before = ({ method, path }) => (method === "POST" && path === "/api/drafts" ? new Promise((r) => (answer = r)) : undefined);
  await ben.by("new-post").click();
  await expect.poll(() => ben.asked((c) => c.method === "POST").length).toBe(1);
  await ben.to("People");
  answer();
  await expect.poll(() => mock.posts.length).toBe(1);
  await expect(ben.page).toHaveURL(/\/people$/);
  await ben.to("New post");
  await expect(ben.by("new-caption")).toHaveValue("");
});

test("becoming somebody else while a file is on its way asks first", async ({ meet, mock }) => {
  mock.standstill = ({ part }) => (part > 1 ? new Promise(() => {}) : undefined);
  const ana = await meet("/new", "ana");
  await ana.post(mp4(20 * MIB), "My crossing");
  await expect(ana.by("part-1")).toHaveAttribute("data-state", "sent");
  await ana.by("switcher").selectOption("ben");
  await expect(ana.by("switch-sure")).toContainText("Ana's upload will stop. It can go on under My drafts with the same file.");
  await ana.by("switch-stay").click();
  await expect(ana.by("switch-sure")).toHaveCount(0);
  await expect(ana.by("switcher")).toHaveValue("ana");
  await expect(ana.by("part-1")).toBeVisible();
  await ana.by("switcher").selectOption("ben");
  await expect(ana.by("switch-stay")).toBeFocused();
  await ana.page.keyboard.press("Escape");
  await expect(ana.by("switch-sure")).toHaveCount(0);
  await expect(ana.by("switcher")).toHaveValue("ana");
  await ana.by("switcher").selectOption("ben");
  await ana.by("switch-go").click();
  await expect(ana.by("switcher")).toHaveValue("ben");
  await expect(ana.by("no-drafts")).toBeVisible();
  await ana.by("switcher").selectOption("ana"); // nothing is on its way now: at once
  await expect(ana.by("go-on")).toBeAttached();
});

test("a file that changed on this computer isn't an outage: it can be chosen again there and then", async ({ meet, mock }, info) => {
  const file = info.outputPath("changing.mp4");
  const before = bytes(12 * MIB);
  writeFileSync(file, before);
  const ben = await meet("/new", "ben");
  let go = () => {};
  mock.before = ({ path }) => (path.endsWith("/addresses") ? new Promise((r) => (go = r)) : undefined);
  await ben.by("new-file").setInputFiles(file);
  await ben.by("new-caption").fill("Edited meanwhile");
  await ben.by("new-post").click();
  await expect.poll(() => ben.asked((c) => c.path.endsWith("/addresses")).length).toBe(1);
  writeFileSync(file, bytes(12 * MIB + 5, 3));
  mock.before = null;
  go();
  await expect(ben.by("upload-stopped")).toContainText(/changed or moved on this computer/);
  await expect(ben.by("upload-stopped")).not.toContainText("Storage");
  await expect(ben.by("try-again")).toHaveCount(0);
  await ben.by("go-on").setInputFiles(file);
  await expect(ben.by("not-the-same-file")).toBeVisible();
  writeFileSync(file, before);
  await ben.by("go-on").setInputFiles(file);
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(1);
});

test("the key stays until the upload has begun: a lost answer, then storage away, is still one draft", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  let [posts, uploads] = [0, 0];
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/drafts" ? (++posts === 1 ? "lost" : undefined) : path.endsWith("/upload") && ++uploads === 1 ? { code: "storage-unavailable" } : undefined);
  await ben.post(jpg(), "Once");
  await expect(ben.by("post-failed")).toBeVisible();
  await ben.by("new-post").click();
  await expect(ben.by("storage-away")).toBeVisible();
  await ben.by("new-post").click();
  await expect(ben.page.locator("[data-status=posted]")).toHaveCount(1);
  expect(mock.drafts.size).toBe(1);
});

test("another tab doesn't say that it stopped, and sees how it goes on", async ({ meet, mock }) => {
  const held: (() => void)[] = [];
  mock.standstill = ({ part }) => (part > 2 ? new Promise<void>((r) => held.push(r)) : undefined);
  const ben = await meet("/new", "ben");
  await ben.post(mp4(20 * MIB), "One file");
  await expect(ben.page.locator("[data-state=sent]")).toHaveCount(2);
  const other = await ben.page.context().newPage();
  await other.goto(`${mock.origins.app}/drafts`);
  await expect(other.getByTestId("draft-says")).toContainText("2 of 4 parts arrived");
  await expect(other.getByTestId("draft-says")).not.toContainText(/stopped/i);
  mock.standstill = null;
  held.forEach((go) => go());
  await expect(other.locator("[data-status=posted]")).toHaveCount(1);
});

for (const [width, height] of [[390, 844], [1280, 860]])
  test(`a chosen picture leaves room for the caption and Post at ${width} x ${height}`, async ({ meet }, info) => {
    const ben = await meet("/new", "ben", { viewport: { width, height } });
    for (const scene of ["hills", "harbour"]) {
      await ben.by("new-file").setInputFiles(path.join(MEDIA, scene, "source.jpg"));
      await expect(ben.page.getByAltText("The photo you chose")).toBeVisible();
      await ben.page.waitForTimeout(300);
      const bar = await ben.by("behind-the-scenes-toggle").evaluate((b) => b.getBoundingClientRect().top);
      const tabs = await ben.page.getByRole("navigation", { name: "Screens" }).evaluate((n) => (getComputedStyle(n).position === "fixed" ? n.getBoundingClientRect().top : Infinity));
      for (const id of ["new-caption", "new-post"]) expect(await ben.by(id).evaluate((e) => e.getBoundingClientRect().bottom), `${id} with ${scene}`).toBeLessThanOrEqual(Math.min(bar, tabs));
      await ben.page.screenshot({ path: info.outputPath(`new-${scene}-${width}.png`) });
    }
  });

test("checked before anything is sent", async ({ meet, mock }) => {
  const ben = await meet("/new", "ben");
  await expect(ben.by("limits")).toHaveText("Photos up to 8 MB in JPEG, PNG or WebP. Videos up to 200 MB, 90 seconds and 1920 × 1080.");
  await ben.by("new-post").click();
  await expect(ben.by("file-says")).toHaveText("Choose a photo or a video first.");
  await expect(ben.by("new-file")).toBeFocused();
  await ben.by("new-file").setInputFiles(jpg(8 * MIB + 1));
  await expect(ben.by("file-says")).toHaveText(/larger than 8 MB/);
  await ben.by("new-file").setInputFiles(jpg());
  await ben.by("new-caption").fill("x".repeat(2001));
  await ben.by("new-post").click();
  await expect(ben.by("caption-says")).toHaveText("At most 2,000 characters; this has 2,001.");
  const png = Buffer.alloc(64);
  png.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 0x4e, 0x20, 0, 0, 0x4e, 0x20]);
  await ben.by("new-file").setInputFiles({ name: "huge.png", mimeType: "image/png", buffer: png });
  await expect(ben.by("looks-refused")).toHaveText(/20,000 × 20,000/);
  await expect(ben.by("no-preview")).toBeVisible();
  await ben.by("new-file").setInputFiles({ name: "IMG_1.HEIC", mimeType: "", buffer: bytes(100) });
  await expect(ben.by("looks-refused")).toHaveText(/HEIC/);
  expect(ben.asked((c) => c.method === "POST").length).toBe(0);
  for (let i = 0; i < 10; i++) mock.draft("ben", { caption: `${i}` });
  await ben.by("new-caption").fill("one too many");
  await ben.by("new-post").click();
  await expect(ben.by("too-many-drafts")).toHaveText(/You have 10 unfinished uploads/);
});

test("drafts that can't be had: what it has, and it asks again", async ({ meet, mock }) => {
  mock.draft("ben", { caption: "Half" });
  mock.down.database = true;
  const ben = await meet("/drafts", "ben");
  await expect(ben.by("not-answering")).toBeVisible();
  mock.down.database = false;
  await expect(ben.page.locator("[data-status=uploading]")).toBeVisible();
  await expect(ben.by("not-answering")).toHaveCount(0);
});
