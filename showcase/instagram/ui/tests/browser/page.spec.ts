import { furnish } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

test("nobody yet: choose, and it is remembered", async ({ meet, mock }) => {
  furnish(mock);
  const somebody = await meet("/", null);
  await somebody.by("be-ana").click();
  await expect(somebody.by("switcher")).toHaveAttribute("data-person", "ana");
  await expect(somebody.by("picture").first()).toBeVisible();
  await somebody.page.reload();
  await expect(somebody.by("switcher")).toHaveValue("ana");
});

test("the switcher is off: the page says so", async ({ meet, mock }) => {
  mock.demo = false;
  const somebody = await meet("/", null);
  await expect(somebody.by("switcher-off")).toBeVisible();
  await expect(somebody.by("switcher")).toHaveCount(0);
});

test("follow-service away: names stay, counts aren't there, the grid is; then all of it", async ({ meet, mock }) => {
  furnish(mock);
  mock.down.follow = true;
  const ana = await meet("/people", "ana");
  await expect(ana.by("people-away")).toContainText("Not available right now");
  await ana.by("person-ben").getByRole("link").click();
  await expect(ana.by("followers")).toHaveText("Not available right now");
  await expect(ana.by("following")).toHaveText("Not available right now");
  await expect(ana.by("posts-count")).toHaveText("13");
  await expect(ana.by("grid").getByRole("link").first()).toBeVisible();
  await expect(ana.by("follow")).toHaveCount(0);
  mock.down.follow = false;
  await expect(ana.by("followers")).toHaveText("2");
  await expect(ana.by("unfollow")).toBeVisible();
});

test("a follow that fails says so and changes nothing", async ({ meet, mock }) => {
  const ana = await meet("/people/ben", "ana");
  mock.instead = ({ method }) => (method === "PUT" ? { code: "database-unavailable" } : undefined);
  await ana.by("follow").click();
  await expect(ana.by("follow-failed")).toBeVisible();
  await expect(ana.by("follow")).toBeVisible();
  mock.instead = null;
  await ana.by("follow").click();
  await expect(ana.by("unfollow")).toBeVisible();
  await expect(ana.by("follow-failed")).toHaveCount(0);
});

test("a profile: counts, the grid page by page, its small files, and post-service away", async ({ meet, mock }) => {
  for (let i = 0; i < 45; i++) mock.post("ben", `no. ${i}`, "harbour", Date.now() - (i + 1) * 60_000);
  const ana = await meet("/people/ben", "ana");
  await expect(ana.by("posts-count")).toHaveText("45");
  await expect.poll(async () => {
    await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
    return ana.by("grid").getByRole("listitem").count();
  }).toBe(45);
  await expect(ana.by("picture").first()).toHaveAttribute("data-there", "true");
  expect(await ana.by("picture").first().evaluate((i: HTMLImageElement) => i.currentSrc)).toMatch(/320\.webp$/);
  mock.down.post = true;
  await ana.page.reload();
  await expect(ana.by("not-answering")).toHaveText(/Ben's posts aren't answering/);
  mock.down.post = false;
  await expect(ana.by("posts-count")).toHaveText("45");
});

test("back from a post a profile is where it was", async ({ meet, mock }) => {
  for (let i = 0; i < 90; i++) mock.post("ben", `no. ${i}`, "harbour", Date.now() - (i + 1) * 60_000);
  const ana = await meet("/people/ben", "ana");
  const tiles = ana.by("grid").getByRole("listitem");
  await expect.poll(async () => {
    await ana.page.evaluate(() => scrollTo(0, document.body.scrollHeight));
    return tiles.count();
  }).toBe(90);
  const top = () => tiles.nth(80).evaluate((t) => Math.round(t.getBoundingClientRect().top));
  await tiles.nth(80).scrollIntoViewIfNeeded();
  const place = await top();
  await tiles.nth(80).getByRole("link").click();
  await expect(ana.by("caption")).toBeVisible();
  await ana.page.goBack();
  await expect(tiles).toHaveCount(90);
  await expect.poll(top).toBe(place);
  await ana.page.waitForTimeout(500);
  expect(await top()).toBe(place);
  await ana.to("People");
  await ana.by("person-ben").getByRole("link").click();
  await expect(tiles.first()).toBeInViewport();
});

test("the switcher by keyboard: a key that would change it at once opens it instead", async ({ meet, mock }) => {
  furnish(mock);
  const ana = await meet("/", "ana");
  await ana.by("switcher").focus();
  const pressed = await ana.by("switcher").evaluate((s: HTMLSelectElement) => {
    let opened = 0;
    s.showPicker = () => void opened++;
    return ["ArrowDown", "ArrowUp", "End", "b", "Tab"].map((key) => {
      const e = new KeyboardEvent("keydown", { key, bubbles: true, cancelable: true });
      s.dispatchEvent(e);
      return [key, e.defaultPrevented, opened];
    });
  });
  expect(pressed).toEqual([["ArrowDown", true, 1], ["ArrowUp", true, 2], ["End", true, 3], ["b", true, 4], ["Tab", false, 4]]);
  await expect(ana.by("switcher")).toHaveValue("ana");
});

test("what isn't there", async ({ meet, mock }) => {
  const draft = mock.draft("ben");
  const ana = await meet(`/posts/${draft.id}`, "ana");
  await expect(ana.by("not-here")).toBeVisible();
  await ana.open("/people/nobody-at-all");
  await expect(ana.by("nobody")).toBeVisible();
  await ana.open("/else/where");
  await expect(ana.by("nowhere")).toBeVisible();
});

test("behind the scenes: calls with their traces, the copies, and no secret", async ({ meet, mock }) => {
  furnish(mock);
  const post = mock.posts.find((p) => p.author === "the-gallery")!;
  const ana = await meet(`/posts/${post.id}`, "ana");
  await ana.by("behind-the-scenes-toggle").click();
  await expect(ana.by("fact-copied")).toHaveText("Popular account: copied to nobody, fetched on reading");
  await expect(ana.by("fact-cache")).toBeVisible();
  await expect(ana.by("trace-link").first()).toHaveAttribute("href", /^http:\/\/localhost:31130\/trace\/[0-9a-f]{32}$/);
  await expect(ana.by("request-log-row").filter({ hasText: `/api/posts/${post.id}/copies` })).toHaveCount(1);
  await ana.to("Feed");
  await expect(ana.by("fact-feed-stored")).toBeVisible();
  await expect(ana.by("request-log-row").filter({ hasText: "/newest" })).toHaveCount(0);
  await ana.by("all-calls").check();
  await expect(ana.by("request-log-row").filter({ hasText: "/newest" }).first()).toBeVisible();
  expect(await ana.by("behind-the-scenes").innerText()).not.toMatch(/Signature|X-Amz|secret/);
});

test("by keyboard alone: into the feed, a post, a person, follow", async ({ meet, mock }) => {
  furnish(mock);
  const dan = await meet("/people", "dan");
  const { page } = dan;
  await expect(dan.by("person-ben")).toBeVisible();
  await page.keyboard.press("Tab");
  await expect(page.getByRole("link", { name: "Skip to the screen" })).toBeFocused();
  await page.keyboard.press("Enter");
  const until = async (locator: import("@playwright/test").Locator) => {
    for (let i = 0; i < 40; i++) {
      await page.keyboard.press("Tab");
      if (await locator.evaluate((e) => e === document.activeElement)) {
        expect(await locator.evaluate((e) => getComputedStyle(e).outlineStyle), "its focus can be seen").toBe("solid");
        // Not under the bars.
        const hidden = await locator.evaluate((e) => {
          const { left, top, width, height } = e.getBoundingClientRect();
          const on = document.elementFromPoint(left + width / 2, top + height / 2);
          return !on || !(e.contains(on) || on.contains(e));
        });
        expect(hidden, "and isn't behind something").toBe(false);
        return;
      }
    }
    throw new Error("can't be reached with Tab");
  };
  await until(dan.by("person-ben").getByTestId("follow"));
  await page.keyboard.press("Enter");
  await expect(dan.by("person-ben").getByTestId("unfollow")).toBeFocused();
  await until(page.getByRole("navigation", { name: "Screens" }).getByRole("link", { name: "Feed" }));
  await page.keyboard.press("Enter");
  await expect(dan.by("picture").first()).toBeVisible();
  const first = page.locator("article").first();
  await until(first.getByRole("link").first());
  await until(first.locator("a:has(time)"));
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/\/posts\//);
});

for (const width of [320, 390, 768, 1280])
  test(`nothing is wider than the window at ${width}`, async ({ meet, mock }) => {
    furnish(mock);
    mock.post("ben", `Averyveryverylongwordwithoutanyspaces${"o".repeat(300)}`, "moon");
    mock.draft("ben", { caption: "o".repeat(200), status: "uploading" });
    const ben = await meet("/", "ben", { viewport: { width, height: 800 } });
    for (const path of ["/", "/new", "/drafts", "/people", "/people/ben", `/posts/${mock.posts[0].id}`]) {
      await ben.open(path);
      await expect(ben.page.getByRole("main")).not.toBeEmpty();
      await ben.page.waitForTimeout(300);
      expect(await ben.page.evaluate(() => document.documentElement.scrollWidth), path).toBeLessThanOrEqual(width);
    }
  });
