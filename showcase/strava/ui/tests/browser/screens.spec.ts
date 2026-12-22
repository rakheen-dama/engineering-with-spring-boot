import { out, furnish } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

test("nobody yet: choosing somebody is the first thing, and it is kept", async ({ phone, mock }) => {
  await phone.page.goto(mock.origin);
  await phone.page.getByTestId("be-ben").click();
  await expect(phone.recorder).toHaveAttribute("data-state", "ready");
  const next = await phone.context.newPage();
  await next.goto(`${mock.origin}/feed`);
  await expect(next.getByTestId("switcher")).toHaveAttribute("data-athlete", "ben");
});

test("following: the marker moves steadily, every point comes once, and nothing is left when the friendship is over", async ({ phone, mock }) => {
  const stop = out(mock, "ada");
  const page = await phone.open("/feed", "ben");
  await page.getByTestId("out-ada").click();
  const marker = page.getByTestId("marker");
  await expect(marker).toBeVisible();
  await expect(page.getByTestId("follow-state")).toHaveAttribute("data-state", "RECORDING");
  const stood = await marker.evaluate(async (m) => {
    let longest = 0;
    let [last, since] = ["", performance.now()];
    const until = performance.now() + 9000;
    while (performance.now() < until) {
      await new Promise(requestAnimationFrame);
      const now = `${m.dataset.lat} ${m.dataset.lon}`;
      if (now !== last) [last, since] = [now, performance.now()];
      longest = Math.max(longest, performance.now() - since);
    }
    return longest;
  });
  expect(stood).toBeLessThan(1000);
  const polls = mock.calls.filter((c) => c.method === "GET" && c.path === "/api/athletes/ada/live" && c.status === 200);
  const seqs = polls.flatMap((c) => c.answer.points.seq);
  expect(new Set(seqs).size).toBe(seqs.length);
  expect(seqs.length).toBeGreaterThan(42);

  mock.down.live = true;
  await expect(page.getByTestId("follow-state")).toHaveAttribute("data-state", "unavailable");
  await expect(marker).toBeVisible();
  mock.down.live = false;
  await expect(page.getByTestId("follow-state")).toHaveAttribute("data-state", "RECORDING");
  stop();
  await expect(page.getByTestId("follow-state")).toHaveAttribute("data-state", "no-signal", { timeout: 16_000 });
  await expect(page.getByTestId("follow-state")).toContainText(/No signal since \d\d:\d\d/);
  mock.say("ada", "ben", false);
  await expect(page.getByTestId("follow-state")).toHaveAttribute("data-state", "not-out");
  await expect(marker).toHaveCount(0);
});

test("a name the server doesn't know isn't asked for again at once", async ({ phone, mock }) => {
  mock.past("ben", "RUN", 3_600_000, 5);
  mock.activities.set("zed/x", { ...mock.past("dunja", "RUN", 7_200_000, 5), athleteId: "zed" });
  await phone.open("/follow/nobody");
  const names = () => mock.calls.filter((c) => c.path === "/api/athletes" && c.query.includes("nobody")).length;
  await expect.poll(names).toBe(1);
  await phone.page.waitForTimeout(3000);
  expect(names()).toBe(1);
  // Some known, one not: a board.
  await phone.page.evaluate(() => localStorage.removeItem("fellmark-people"));
  await phone.page.route("**/api/people", (route) => route.abort());
  await phone.page.goto(`${mock.origin}/boards`);
  await expect(phone.page.getByTestId("board-zed")).toBeVisible();
  const board = () => mock.calls.filter((c) => c.path === "/api/athletes" && c.query.includes("zed")).length;
  await expect.poll(board).toBe(1);
  await phone.page.waitForTimeout(2000);
  expect(board()).toBe(1);
});

test("a hidden tab asks nothing, and asks at once when it is shown again", async ({ phone, mock }) => {
  const page = await phone.open("/follow/emil");
  await expect(page.getByTestId("follow-state")).toHaveAttribute("data-state", "not-out");
  const hide = (hidden: boolean) => page.evaluate((h) => {
    Object.defineProperty(document, "hidden", { configurable: true, get: () => h });
    document.dispatchEvent(new Event("visibilitychange"));
  }, hidden);
  await hide(true);
  await page.waitForTimeout(2500);
  const asked = mock.calls.length;
  await page.waitForTimeout(4500);
  expect(mock.calls.length).toBe(asked);
  await hide(false);
  await expect.poll(() => mock.calls.length, { timeout: 1000 }).toBeGreaterThan(asked);
});

test("the route of an archived activity while storage is away: figures and outline, then all of it without a reload", async ({ phone, mock }) => {
  const { old } = furnish(mock);
  mock.down.storage = true;
  const page = await phone.open(`/activities/ada/${old.page.activityId}`);
  await expect(page.getByTestId("route-unavailable")).toContainText("The full route can't be loaded right now");
  await expect(page.getByTestId("route")).toHaveAttribute("data-kind", "outline");
  await expect(page.getByTestId("route")).toHaveAttribute("data-points", "64");
  await expect(page.getByTestId("activity-distance")).toHaveAttribute("data-value", String(old.page.distanceMeters));
  mock.down.storage = false;
  await expect(page.getByTestId("route")).toHaveAttribute("data-kind", "full");
  await expect(page.getByTestId("route-unavailable")).toHaveCount(0);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("fact-route-from-archive")).toBeVisible();
  await expect(page.getByTestId("trace-link").first()).toHaveAttribute("href", /^http:\/\/localhost:31130\/trace\/[0-9a-f]{32}$/);
});

test("the type can be corrected, and an activity deleted, after a question; only by its athlete", async ({ phone, mock }) => {
  const { ada } = furnish(mock);
  const page = await phone.open(`/activities/ada/${ada.page.activityId}`);
  await page.getByTestId("change-type").click();
  await expect(page.getByTestId("activity-distance")).toHaveAttribute("data-type", "RUN");
  await page.getByTestId("delete").click();
  await page.getByTestId("keep").click();
  expect(ada.page.state).toBe("COMPLETE");
  await page.getByTestId("delete").click();
  await page.getByTestId("confirm-delete").click();
  await expect(page).toHaveURL(/\/feed$/);
  expect(ada.page.state).toBe("DELETED");
  const ben = mock.of("ben")[0];
  await page.goto(`${mock.origin}/activities/ben/${ben.page.activityId}`);
  await expect(page.getByTestId("activity-distance")).toBeVisible();
  await expect(page.getByTestId("delete")).toHaveCount(0);
  await page.goto(`${mock.origin}/activities/cleo/${mock.of("cleo")[0].page.activityId}`);
  await expect(page.getByTestId("activity-not-found")).toBeVisible();
});

test("the feed: older ones on request, and new ones come in above them", async ({ phone, mock }) => {
  for (let i = 1; i <= 25; i++) mock.past("ben", "RUN", i * 3_600_000, 5);
  const page = await phone.open("/feed");
  const rows = page.locator("[data-testid^=activity-]");
  await expect(rows).toHaveCount(20);
  await page.getByTestId("feed-more").click();
  await expect(rows).toHaveCount(25);
  const { page: newest } = mock.past("dunja", "RUN", 400_000, 5);
  await expect(page.getByTestId(`activity-${newest.activityId}`)).toBeVisible({ timeout: 12_000 });
  await expect(rows).toHaveCount(26);
  await expect(rows.first()).toHaveAttribute("data-testid", `activity-${newest.activityId}`);
});

test("boards: the caller's place; while they are made again or away, no old numbers", async ({ phone, mock }) => {
  furnish(mock);
  const page = await phone.open("/boards");
  const board = page.getByTestId("board");
  await expect(board).toHaveAttribute("data-state", "there");
  await expect(page.getByTestId("my-place")).toHaveAttribute("data-rank", /\d/);
  await expect(page.getByTestId("region").locator("option")).toHaveText(["The world", "United Kingdom", "Norway"]);
  await page.getByTestId("region").selectOption("NO");
  await page.getByTestId("board-type-RIDE").click();
  await expect(page.getByTestId("board-emil")).toBeVisible();
  await expect(page.getByTestId("board-ada")).toHaveCount(0);
  mock.down.rebuilding = true;
  await expect(board).toHaveAttribute("data-state", "being-rebuilt", { timeout: 12_000 });
  await expect(page.getByTestId("board-emil")).toHaveCount(0);
  await expect(page.getByTestId("board-says")).toContainText("This is being put together again.");
  mock.down.rebuilding = false;
  await expect(board).toHaveAttribute("data-state", "there", { timeout: 4000 });
  mock.down.leaderboard = true;
  await page.getByTestId("window-day").click();
  await expect(board).toHaveAttribute("data-state", "unavailable");
});

test("the open board looks again every 5 s: an outage that begins just after a look is said within 10 s (ACCEPTANCE.md J5.2)", async ({ phone, mock }) => {
  furnish(mock);
  const page = await phone.open("/boards");
  const board = page.getByTestId("board");
  await expect(board).toHaveAttribute("data-state", "there");
  const looks = () => mock.calls.filter((c) => c.path.startsWith("/api/leaderboards/")).length;
  const before = looks();
  await expect.poll(looks, { timeout: 12_000 }).toBeGreaterThan(before);
  mock.down.leaderboard = true;
  const down = Date.now();
  await expect(board).toHaveAttribute("data-state", "unavailable", { timeout: 6_500 });
  console.log(`  said ${Date.now() - down} ms after the outage began`);
});

test("friends: ask, accept, withdraw and undo; a companion goes out", async ({ phone, mock }) => {
  const page = await phone.open("/friends");
  await page.getByTestId("accept-goran").click();
  await expect(page.getByTestId("friend-goran")).toHaveAttribute("data-status", "friends");
  await page.getByTestId("ask-id").fill("Not an id!");
  await page.getByTestId("ask").click();
  await expect(page.getByRole("alert")).toContainText("2 to 32");
  await page.getByTestId("ask-id").fill("nobody");
  await page.getByTestId("ask").click();
  await expect(page.getByTestId("failure")).toContainText("There is nothing here.");
  await page.getByTestId("ask-id").fill("cleo");
  await page.getByTestId("ask").click();
  await expect(page.getByTestId("friend-cleo")).toHaveAttribute("data-status", "asked");
  await page.getByTestId("withdraw-ben").click();
  await expect(page.getByTestId("friend-ben")).toHaveCount(0);
  expect(mock.friends("ada", "ben")).toBe(false);
  await page.getByTestId("undo-withdraw").click();
  await expect(page.getByTestId("friend-ben")).toHaveAttribute("data-status", "friends");
  await page.getByTestId("send-out-emil").click();
  await expect(page.getByTestId("call-back-emil")).toBeVisible();
  mock.down.companions = true;
  await expect(page.getByTestId("companions-unavailable")).toContainText("The companions aren't answering");
});

test("other people's words stay words, in their place", async ({ phone, mock }) => {
  const names: Record<string, string> = { ben: '<img src=x onerror="window.hurt=1">', dunja: "\u202Egnorw eht yaw", emil: "\u200b", goran: "W".repeat(40) };
  mock.people = mock.people.map((p) => ({ ...p, name: names[p.athleteId] ?? p.name }));
  furnish(mock);
  const page = await phone.open("/feed");
  await expect(page.getByText(names.ben).first()).toBeVisible();
  for (const path of ["/feed", "/boards", "/friends", `/activities/ben/${mock.of("ben")[0].page.activityId}`]) {
    await page.goto(mock.origin + path);
    await expect(page.locator("main bdi").first()).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth), path).toBeLessThanOrEqual(0);
  }
  expect(await page.evaluate(() => (window as any).hurt)).toBeUndefined();
  await page.goto(`${mock.origin}/friends`);
  await expect(page.getByTestId("friend-emil")).toContainText("emil"); // a name that can't be seen is no name
});

test("somebody else is chosen: nothing of the one before is on the screen", async ({ phone, mock }) => {
  furnish(mock);
  const page = await phone.open("/feed");
  await page.getByTestId("feed-mine").click();
  const mine = page.getByTestId(`activity-${mock.of("ada")[0].page.activityId}`);
  await expect(mine).toBeVisible();
  let answer = () => {};
  mock.hold = ({ as }) => (as === "cleo" ? new Promise((ok) => (answer = ok)) : undefined);
  await page.getByTestId("switcher").click();
  await page.getByTestId("person-cleo").click();
  await expect(page.getByTestId("switcher")).toHaveAttribute("data-athlete", "cleo");
  await expect(mine).toHaveCount(0);
  mock.hold = null;
  answer();
});

test("everything that can be pressed has a name, on every screen", async ({ phone, mock }) => {
  const { ada } = furnish(mock);
  const stop = out(mock, "emil");
  const page = await phone.open();
  for (const [path, testId] of [["/", "start"], ["/feed", "out-emil"], ["/follow/emil", "marker"], [`/activities/ada/${ada.page.activityId}`, "delete"], ["/boards", "my-place"], ["/friends", "send-out-emil"]]) {
    await page.goto(mock.origin + path);
    await expect(page.getByTestId(testId)).toBeVisible();
    const nameless = (await page.locator("body").ariaSnapshot()).split("\n").filter((l) => /^\s*- (button|link|textbox|combobox|checkbox|radio|img)(:| \[|$)/.test(l));
    expect(nameless, path).toEqual([]);
    expect(await page.locator("h1").count(), path).toBe(1);
  }
  stop();
});

test("the demo is off: it says so instead of failing", async ({ phone, mock }) => {
  mock.demo = false;
  await phone.page.goto(mock.origin);
  await expect(phone.page.getByTestId("switcher-off")).toBeVisible();
});

test("with the keyboard alone: record, switch, and back", async ({ phone, mock }) => {
  const page = await phone.open();
  const tabTo = async (testId: string) => {
    for (let i = 0; i < 40; i++) {
      await page.keyboard.press("Tab");
      const here = await page.evaluate(() => {
        const a = document.activeElement as HTMLElement;
        const seen = a.matches("input.sr-only") ? a.closest("label")! : a;
        return { testId: a.dataset.testid ?? a.closest("label")?.dataset.testid, outline: getComputedStyle(seen).outlineStyle !== "none" };
      });
      expect(here.outline, `${here.testId} shows that it has the focus`).toBe(true);
      if (here.testId === testId) return;
    }
    throw new Error(`${testId} can't be reached`);
  };
  await expect(page.getByTestId("start")).toBeVisible();
  await tabTo("type-RUN");
  await page.keyboard.press("ArrowRight");
  await expect(page.getByTestId("type-RIDE").locator("input")).toBeChecked();
  await tabTo("start");
  await page.keyboard.press("Enter");
  await expect(phone.recorder).toHaveAttribute("data-state", "RECORDING");
  await page.locator("body").press("Home");
  await tabTo("finish");
  await page.keyboard.press("Enter");
  await expect.poll(() => mock.of("ada").length).toBe(1);
});
