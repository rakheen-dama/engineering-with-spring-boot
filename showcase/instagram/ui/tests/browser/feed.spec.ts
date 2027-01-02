import { furnish, type Mock } from "../../dev/mock.ts";
import { expect, test, type Someone } from "./fixtures.ts";

const ids = (posts: { id: string }[]) => posts.map((p) => p.id);
const many = (mock: Mock, n: number, author = "ben") => ids(Array.from({ length: n }, (_, i) => mock.post(author, `${author} ${n - i}`, "oranges", Date.now() - (i + 1) * 60_000)));
const inView = (someone: Someone, id: string) => someone.by(`post-${id}`).evaluate((p) => p.getBoundingClientRect().top);

test("new posts wait behind a notice, nothing moves, and pressing it shows them", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  const old = many(mock, 12);
  const ana = await meet("/", "ana");
  await expect(ana.by("feed")).toHaveAttribute("data-source", "built");
  await ana.by(`post-${old[4]}`).scrollIntoViewIfNeeded();
  const before = await inView(ana, old[4]);
  const fresh = [mock.post("ben", "a").id, mock.post("ben", "b").id, mock.post("ben", "c").id].reverse();
  await expect(ana.by("new-posts")).toHaveText("3 new posts");
  await expect(ana.by("new-posts")).toHaveAttribute("data-count", "3");
  expect(await inView(ana, old[4])).toBe(before);
  expect(await ana.posts()).toEqual(old);
  await ana.by("new-posts").click();
  await expect(ana.by("new-posts")).toHaveCount(0);
  await expect.poll(ana.posts).toEqual([...fresh, ...old]);
  expect(await ana.page.evaluate(() => scrollY)).toBe(0);
});

test("scrolled to the end: every post once, in order, whatever comes meanwhile", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  const old = many(mock, 47);
  const ana = await meet("/", "ana");
  await expect(ana.by("picture").first()).toBeVisible();
  mock.post("ben", "meanwhile");
  await expect.poll(async () => {
    await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
    return ana.by("feed-end").count();
  }).toBe(1);
  expect(await ana.posts()).toEqual(old);
  expect(ana.asked((c) => c.path === "/api/feed").map((c) => c.query)).toEqual(["?limit=20", `?limit=20&cursor=${old[19]}`, `?limit=20&cursor=${old[39]}`]);
  await expect(ana.by("new-posts")).toHaveAttribute("data-count", "1");
});

test("a follow changes the feed by itself at the top, and says so further down", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  const bens = many(mock, 10);
  const dans = many(mock, 3, "dan");
  const ana = await meet("/people/dan", "ana");
  await ana.by("follow").click();
  await expect(ana.by("unfollow")).toBeVisible();
  await expect(ana.by("followers")).toHaveText("1");
  await ana.to("Feed");
  await expect.poll(async () => (await ana.posts()).length).toBe(13);
  expect((await ana.posts()).filter((p) => dans.includes(p))).toEqual(dans);
  expect([...(await ana.posts())].sort().reverse()).toEqual(await ana.posts());

  // Elsewhere, while she is further down.
  await ana.by(`post-${bens[6]}`).scrollIntoViewIfNeeded();
  await ana.page.request.delete(`${mock.origins.app}/api/people/dan/follow`, { headers: { "X-Acting-As": "ana" } });
  await expect(ana.by("feed-changed")).toBeVisible();
  expect((await ana.posts()).length).toBe(13);
  await ana.by("feed-changed").click();
  await expect.poll(ana.posts).toEqual(bens);
});

test("unfollowed: gone at once, from later pages too, although the stored feed still has them", async ({ meet, mock }) => {
  mock.lagMs = 60_000; // nothing is cleared out during this test
  mock.follow("ana", "ben", "dan");
  for (let i = 0; i < 50; i++) mock.post(i % 2 ? "ben" : "dan", `no. ${i}`, "oranges", Date.now() - (i + 1) * 60_000);
  const ana = await meet("/", "ana");
  await expect(ana.page.locator("article[data-author=dan]").first()).toBeVisible();
  await ana.page.locator("article[data-author=dan]").first().getByRole("link", { name: "Dan" }).click();
  await ana.by("unfollow").click();
  await expect(ana.by("follow")).toBeVisible();
  mock.post("dan", "after that");
  await ana.to("Feed");
  await expect(ana.page.locator("article[data-author=ben]").first()).toBeVisible();
  await expect.poll(async () => {
    await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
    expect(await ana.page.locator("article[data-author=dan]").count()).toBe(0);
    return ana.by("feed-end").count();
  }).toBe(1);
  expect((await ana.posts()).length).toBe(25);
  const looks = ana.asked((c) => c.path === "/api/feed/newest").length;
  await expect.poll(() => ana.asked((c) => c.path === "/api/feed/newest").length, { timeout: 15_000 }).toBeGreaterThan(looks + 1);
  await expect(ana.by("new-posts")).toHaveCount(0);

  await ana.to("People");
  await ana.by("person-dan").getByTestId("follow").click();
  await expect(ana.by("person-dan").getByTestId("unfollow")).toBeVisible();
  await ana.to("Feed");
  await expect(ana.page.locator("article[data-author=dan]").first()).toBeAttached();
});

test("followed again in another window: shown again here, without a reload", async ({ meet, mock }) => {
  mock.follow("ana", "ben", "dan");
  for (let i = 0; i < 16; i++) mock.post(i % 2 ? "ben" : "dan", `no. ${i}`, "oranges", Date.now() - (i + 1) * 60_000);
  const ana = await meet("/people/dan", "ana");
  const elsewhere = (method: "put" | "delete") => ana.page.request[method](`${mock.origins.app}/api/people/dan/follow`, { headers: { "X-Acting-As": "ana" } });
  const dans = ana.page.locator("article[data-author=dan]");
  await ana.by("unfollow").click();
  await expect(ana.by("follow")).toBeVisible();
  await ana.to("Feed");
  await expect.poll(async () => (await ana.posts()).length).toBe(8);
  await expect(ana.by("feed")).toHaveAttribute("data-revision", "1"); // this unfollow's own
  await expect(dans).toHaveCount(0);
  await elsewhere("put");
  await expect(dans).toHaveCount(8);
  expect([...(await ana.posts())].sort().reverse()).toEqual(await ana.posts());
  mock.post("dan", "A new one");
  await expect(ana.by("new-posts")).toBeVisible();

  // The same, further down: it is said, and nothing moves.
  await ana.to("People");
  await ana.by("person-dan").getByTestId("unfollow").click();
  await expect(ana.by("person-dan").getByTestId("follow")).toBeVisible();
  await ana.to("Feed");
  await expect(ana.by("feed")).toHaveAttribute("data-revision", "3");
  const bens = await ana.posts();
  await ana.by(`post-${bens[4]}`).evaluate((p) => p.scrollIntoView());
  const place = await inView(ana, bens[4]);
  await elsewhere("put");
  await expect(ana.by("feed-changed")).toBeVisible();
  await ana.page.waitForTimeout(3500);
  expect([await dans.count(), await inView(ana, bens[4])]).toEqual([0, place]);
  await ana.by("feed-changed").click();
  await expect(dans).toHaveCount(9);
});

test("partial: says so, shows what there is, and is whole again by itself", async ({ meet, mock }) => {
  mock.follow("ana", "ben", "the-gallery");
  const bens = many(mock, 4);
  const gallery = mock.post("the-gallery", "popular", "dunes");
  mock.down.follow = true;
  const ana = await meet("/", "ana");
  await expect(ana.by("feed-partial")).toHaveText(/Some posts are missing right now/);
  expect(await ana.posts()).toEqual(bens);
  await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
  await expect(ana.by("feed-partial-end")).toBeVisible();
  await expect(ana.by("feed-end")).toHaveCount(0);
  await ana.page.evaluate(() => scrollTo(0, 0));
  mock.down.follow = false;
  await expect(ana.by("feed-partial")).toHaveCount(0);
  await expect.poll(ana.posts).toEqual([gallery.id, ...bens]);
  const asked = ana.asked((c) => c.path === "/api/feed").length;
  const looks = () => ana.asked((c) => c.path === "/api/feed/newest").length;
  const before = looks();
  await expect.poll(looks, { timeout: 15_000 }).toBeGreaterThan(before + 1); // a whole turn after that
  expect(ana.asked((c) => c.path === "/api/feed").length).toBe(asked);
});

test("partial further down: says where, and Try again fills the gap", async ({ meet, mock }) => {
  mock.follow("ana", "ben", "the-gallery");
  const all = [...many(mock, 30), ...Array.from({ length: 3 }, (_, i) => mock.post("the-gallery", "popular", "dunes", Date.now() - (24 + i) * 60_000 - 30_000).id)].sort().reverse();
  const ana = await meet("/", "ana");
  await expect(ana.by("picture").first()).toBeVisible();
  // Nothing is asked by itself meanwhile, so the gap stays for this test to look at.
  mock.before = ({ path }) => (path === "/api/feed/newest" ? new Promise(() => {}) : undefined);
  mock.down.follow = true;
  await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
  await expect(ana.by("feed-partial")).toBeVisible();
  expect((await ana.posts()).length).toBe(30);
  mock.down.follow = false;
  await ana.by("feed-partial").getByRole("button", { name: "Try again" }).click();
  await expect.poll(ana.posts).toEqual(all);
  await expect(ana.by("feed-partial")).toHaveCount(0);
});

test("not answering: keeps what it has, and is there again", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  const old = many(mock, 25);
  const ana = await meet("/", "ana");
  await expect(ana.by("picture").first()).toBeVisible();
  mock.down.post = true;
  await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
  await expect(ana.by("older-failed")).toBeVisible();
  expect(await ana.posts()).toEqual(old.slice(0, 20));
  mock.down.post = false;
  await ana.by("older-failed").getByRole("button", { name: "Try again" }).click();
  await expect(ana.by("feed-end")).toBeVisible();

  mock.post("ben", "new");
  await expect(ana.by("new-posts")).toBeVisible();
  mock.down.database = true;
  await ana.by(`post-${old[20]}`).evaluate((p) => p.scrollIntoView());
  const before = await inView(ana, old[20]);
  await ana.by("new-posts").evaluate((b: HTMLElement) => b.click()); // Playwright's own click scrolls a few pixels first
  await expect(ana.by("not-answering")).toHaveText(/Your feed isn't answering/);
  await expect(ana.by("not-answering"), "where the reader is").toBeInViewport();
  expect(await inView(ana, old[20]), "and it moves nothing").toBe(before);
  expect((await ana.posts()).length).toBe(25);
  // Back again: one message, the right one.
  mock.down.database = false;
  await expect(ana.by("not-answering")).toHaveCount(0);
  for (let i = 0; i < 12; i++) {
    expect([await ana.by("new-posts").count(), await ana.by("feed-changed").count()]).toEqual([1, 0]);
    await ana.page.waitForTimeout(300);
  }
  mock.down.database = true;
  await ana.page.reload();
  await expect(ana.by("not-answering")).toBeVisible();
  mock.down.database = false;
  await expect.poll(async () => (await ana.posts()).length).toBeGreaterThan(0);
  await expect(ana.by("not-answering")).toHaveCount(0);
});

test("feed-service away and the gateway gone: the page says so", async ({ meet, mock }) => {
  mock.down.feed = true;
  const ana = await meet("/", "ana");
  await expect(ana.by("not-answering")).toBeVisible();
  await ana.page.context().setOffline(true);
  await ana.by("not-answering").getByRole("button").click();
  await expect(ana.by("not-answering")).toBeVisible();
  await ana.page.context().setOffline(false);
});

for (const kind of ["new-posts", "feed-changed"])
  test(`impatient presses on ${kind} ask once, until that is answered`, async ({ meet, mock }) => {
    mock.follow("ana", "ben");
    const old = many(mock, 12);
    many(mock, 1, "dan");
    const ana = await meet("/", "ana");
    await ana.by(`post-${old[6]}`).evaluate((p) => p.scrollIntoView());
    if (kind === "new-posts") mock.post("ben", "new");
    else await ana.page.request.put(`${mock.origins.app}/api/people/dan/follow`, { headers: { "X-Acting-As": "ana" } });
    const notice = ana.by(kind);
    await expect(notice).toBeVisible();
    const answers: (() => void)[] = [];
    mock.before = ({ path }) => (path === "/api/feed" ? new Promise((r) => answers.push(r)) : undefined);
    mock.instead = ({ path }) => (path === "/api/feed" ? { code: "posts-unavailable" } : undefined);
    const box = await notice.boundingBox();
    await notice.focus();
    for (let i = 0; i < 4; i++) await ana.page.keyboard.press("Enter");
    await expect(notice).toHaveAttribute("aria-busy", "true");
    await expect(notice).toBeFocused();
    expect(await notice.boundingBox()).toEqual(box);
    await ana.page.waitForTimeout(300);
    expect(answers.length).toBe(1);
    answers[0]();
    await expect(ana.by("not-answering")).toBeVisible();
    mock.instead = null;
    await ana.page.keyboard.press("Enter");
    await expect.poll(() => answers.length).toBe(2);
    mock.before = null;
    answers[1]();
    await expect.poll(async () => (await ana.posts()).length).toBe(13);
    await expect(notice).toHaveCount(0);
  });

test("three looks in a row without an answer: said where the reader is, until one comes", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  const old = many(mock, 12);
  const ana = await meet("/", "ana");
  await ana.by(`post-${old[6]}`).evaluate((p) => p.scrollIntoView());
  const place = await inView(ana, old[6]);
  let failed = 0;
  mock.instead = ({ path }) => (path === "/api/feed/newest" ? (failed++, { code: "database-unavailable" }) : undefined);
  await expect.poll(() => failed, { timeout: 15_000 }).toBe(2);
  await ana.page.waitForTimeout(500);
  expect(await ana.by("not-answering").count(), "two are a hiccup").toBe(0);
  await expect(ana.by("not-answering")).toHaveText(/Your feed isn't answering/);
  expect(failed).toBe(3);
  await expect(ana.by("not-answering")).toBeInViewport();
  expect(await inView(ana, old[6])).toBe(place);
  mock.instead = null;
  await expect(ana.by("not-answering")).toHaveCount(0);
  expect(await inView(ana, old[6])).toBe(place);
});

test("a feed that changes by itself throws nobody elsewhere who has begun to scroll", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  many(mock, 40);
  many(mock, 3, "dan");
  const ana = await meet("/", "ana");
  await expect(ana.by("picture").first()).toBeVisible();
  let answer: (() => void) | null = null;
  mock.before = ({ path }) => (path === "/api/feed" ? new Promise((r) => (answer = r)) : undefined);
  await ana.page.request.put(`${mock.origins.app}/api/people/dan/follow`, { headers: { "X-Acting-As": "ana" } });
  await expect.poll(() => answer !== null).toBe(true);
  const ids = await ana.posts();
  await ana.by(`post-${ids[12]}`).evaluate((p) => p.scrollIntoView());
  const place = await inView(ana, ids[12]);
  mock.before = null;
  answer!();
  await expect(ana.by("feed-changed")).toBeVisible();
  expect(await inView(ana, ids[12])).toBe(place);
});

test("the end isn't the end while posts are missing above", async ({ meet, mock }) => {
  mock.follow("ana", "ben", "the-gallery");
  many(mock, 50);
  mock.post("the-gallery", "popular", "dunes", Date.now() - 24.5 * 60_000);
  const ana = await meet("/", "ana");
  await expect(ana.by("picture").first()).toBeVisible();
  mock.before = ({ path }) => (path === "/api/feed/newest" ? new Promise(() => {}) : undefined);
  mock.instead = ({ path }) => void (path === "/api/feed" && (mock.down.follow = ana.asked((c) => c.path === "/api/feed").length === 2)); // the second page only
  await expect.poll(async () => {
    await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
    return (await ana.posts()).length;
  }).toBe(50);
  await expect(ana.by("feed-partial-end")).toBeVisible();
  await expect(ana.by("feed-end")).toHaveCount(0);
  await ana.by("feed-partial-end").getByRole("button", { name: "Try again" }).click();
  await expect(ana.by("feed-partial")).toHaveCount(0);
  await expect.poll(async () => {
    await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
    return ana.by("feed-end").count();
  }).toBe(1);
  expect((await ana.posts()).length).toBe(51);
});

test("nobody followed: whom to follow, and the first follow fills the page", async ({ meet, mock }) => {
  const bens = many(mock, 2);
  const ana = await meet("/", "ana");
  await expect(ana.by("feed-empty")).toBeVisible();
  await ana.by("person-ben").getByTestId("follow").click();
  await expect.poll(ana.posts).toEqual(bens);
});

test("a hidden tab asks nothing, and at once when it is shown", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  many(mock, 2);
  const ana = await meet("/", "ana");
  await expect.poll(() => ana.asked((c) => c.path === "/api/feed/newest").length).toBeGreaterThan(0);
  const turn = (hidden: boolean) => ana.page.evaluate((hidden) => {
    Object.defineProperty(document, "hidden", { configurable: true, get: () => hidden });
    document.dispatchEvent(new Event("visibilitychange"));
  }, hidden);
  await turn(true);
  const before = mock.calls.length;
  await ana.page.waitForTimeout(7000); // more than two of its turns
  expect(mock.calls.length).toBe(before);
  mock.post("ben", "meanwhile");
  await turn(false);
  await expect(ana.by("new-posts")).toBeVisible({ timeout: 1500 });
});

test("back from a post the feed is where it was", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  const old = many(mock, 15);
  const ana = await meet("/", "ana");
  await ana.by(`post-${old[9]}`).scrollIntoViewIfNeeded();
  const place = await inView(ana, old[9]);
  await ana.by(`post-${old[9]}`).locator("time").click();
  await expect(ana.page).toHaveURL(new RegExp(`/posts/${old[9]}$`));
  await expect.poll(ana.posts).toEqual([old[9]]);
  await ana.page.goBack();
  await expect.poll(() => inView(ana, old[9])).toBe(place);
});

// ── Pictures and videos ──

test("the phone fetches a smaller file than the desktop, and nothing moves when it comes", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  mock.follow("cleo", "ben");
  mock.post("ben", "Harbour", "harbour");
  const chosen = async (someone: Someone) => {
    await expect(someone.by("picture")).toHaveAttribute("data-there", "true");
    return someone.by("picture").evaluate((i: HTMLImageElement) => i.currentSrc.split("/").at(-1));
  };
  const phone = await meet("/", "ana", { viewport: { width: 390, height: 844 }, deviceScaleFactor: 1 });
  expect(await chosen(phone)).toBe("640.webp");
  const desk = await meet("/", "ana", { viewport: { width: 1280, height: 860 }, deviceScaleFactor: 1 });
  expect(await chosen(desk)).toBe("1080.webp");
  expect(await desk.by("picture").evaluate((i) => i.getBoundingClientRect().width)).toBe(680);
  const cleo = await meet("/", "cleo", { viewport: { width: 1280, height: 860 }, deviceScaleFactor: 1 });
  await chosen(cleo);
  await cleo.by("behind-the-scenes-toggle").click();
  await expect(cleo.by("facts")).toContainText("The browser chose 1080.webp: 36.4 kB, from the edge (HIT)");
  expect(mock.files.filter((f) => f.file === "1080.webp").map((f) => f.cache)).toEqual(["MISS", "HIT"]);
});

test("without the edge the previews stay, in their room, and the pictures come when it is back", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  mock.post("ben", "Upright", "hills");
  mock.down.edge = true;
  const ana = await meet("/", "ana");
  const box = () => ana.by("picture").evaluate((i) => i.parentElement!.parentElement!.getBoundingClientRect().height);
  await expect(ana.by("picture")).toHaveAttribute("data-there", "false");
  await expect(ana.page.locator("article img[src^='data:image/webp']")).toBeVisible();
  const room = await box();
  expect(Math.round(room)).toBe(520);
  mock.down.edge = false;
  await expect(ana.by("picture")).toHaveAttribute("data-there", "true", { timeout: 15_000 });
  expect(await box()).toBe(room);
  await expect(ana.page.locator("article img[src^='data:image/webp']")).toHaveCount(0);
});

const playing = (someone: Someone) => someone.by("video").evaluateAll((all) => all.flatMap((v, i) => ((v as HTMLElement).dataset.playing === "true" && !(v as HTMLVideoElement).paused ? [i] : [])));
const alive = (someone: Someone) => someone.by("video").evaluateAll((all) => all.filter((v) => (v as HTMLVideoElement).src !== "").length);

test("videos: one plays at a time, muted, while it is in view; few have a player; it plays to its end", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  for (let i = 0; i < 9; i++) mock.post("ben", `Ferry ${i}`, "ferry", Date.now() - (i + 1) * 60_000);
  const ana = await meet("/", "ana");
  await expect.poll(() => playing(ana)).toEqual([0]);
  expect(await ana.by("video").first().evaluate((v: HTMLVideoElement) => v.muted)).toBe(true);
  for (let i = 1; i < 9; i++) {
    await ana.by("video").nth(i).evaluate((v) => v.scrollIntoView());
    // The last one can't get to the top: it waits for the one above it to end.
    await expect.poll(() => playing(ana), { timeout: 20_000 }).toEqual([i]);
    expect(await alive(ana)).toBeLessThanOrEqual(3);
  }
  await expect.poll(() => ana.by("video").nth(8).evaluate((v: HTMLVideoElement) => v.ended), { timeout: 20_000 }).toBe(true);
  const again = ana.by("play").nth(8);
  await expect(again).toHaveAccessibleName("Play Ben's video again");
  await again.click();
  await expect.poll(() => playing(ana)).toEqual([8]);
});

test("videos: paused by hand stays so; sound stays on for the next one", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  for (let i = 0; i < 5; i++) mock.post("ben", `Ferry ${i}`, "ferry", Date.now() - (i + 1) * 60_000);
  const ana = await meet("/", "ana");
  await expect.poll(() => playing(ana)).toEqual([0]);
  await ana.by("play").first().click();
  await expect.poll(() => playing(ana)).toEqual([]);
  await ana.page.mouse.wheel(0, 20);
  await ana.page.waitForTimeout(500);
  expect(await playing(ana)).toEqual([]);
  await ana.by("sound").first().click();
  await ana.by("play").first().click();
  await expect.poll(() => playing(ana)).toEqual([0]);
  expect(await ana.by("video").first().evaluate((v: HTMLVideoElement) => v.muted)).toBe(false);
  await ana.by("video").nth(2).evaluate((v) => v.scrollIntoView());
  await expect.poll(() => playing(ana)).toEqual([2]);
  expect(await ana.by("video").nth(2).evaluate((v: HTMLVideoElement) => v.muted)).toBe(false);
});

test("videos: when the edge is away it says so, and goes on by itself", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  mock.post("ben", "Ferry", "ferry");
  mock.down.edge = true;
  const ana = await meet("/", "ana");
  await expect(ana.by("video-failed")).toBeVisible({ timeout: 20_000 });
  mock.down.edge = false;
  await expect.poll(() => playing(ana), { timeout: 20_000 }).toEqual([0]);
  await expect(ana.by("video-failed")).toHaveCount(0);
});

test("less motion: no video starts by itself, and a press starts it", async ({ meet, mock }) => {
  mock.follow("ana", "ben");
  mock.post("ben", "Ferry", "ferry");
  const ana = await meet("/", "ana", { viewport: { width: 390, height: 844 }, reducedMotion: "reduce" });
  await expect(ana.by("picture")).toHaveAttribute("data-there", "true");
  await ana.page.waitForTimeout(1000);
  expect([await playing(ana), await alive(ana)]).toEqual([[], 0]);
  await ana.by("play").click();
  await expect.poll(() => playing(ana)).toEqual([0]);
});

test("another person's page has nothing of the one before", async ({ meet, mock }) => {
  furnish(mock);
  const ana = await meet("/", "ana");
  await expect(ana.by("picture").first()).toBeVisible();
  let answer: (() => void) | null = null;
  mock.after = ({ path, person }) => (path === "/api/feed/newest" && person === "ana" ? new Promise((r) => (answer = r)) : undefined);
  await expect.poll(() => answer !== null).toBe(true);
  await ana.by("switcher").selectOption("dan");
  await expect(ana.by("switcher")).toHaveAttribute("data-person", "dan");
  await expect(ana.by("feed-empty")).toBeVisible();
  answer!();
  await ana.page.waitForTimeout(300);
  await expect(ana.by("new-posts")).toHaveCount(0);
  await ana.page.reload();
  await expect(ana.by("switcher")).toHaveValue("dan");
});
