import { furnish } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

test("the shelf: benches, where one left off, and only one's own", async ({ mock, as, page }) => {
  const { long } = furnish(mock);
  await as("ines");
  await expect(page.getByTestId(`pick-up-${long.id}`)).toContainText("Pick up at 0:18");
  await expect(page.getByTestId("shelf").getByRole("heading", { level: 2 })).toHaveText(["Pick up where you left off", "Spoke & Chain", "Kiln Lane Pottery"]);
  await expect(page.getByTestId("shelf").getByText("Glazing the inside of a mug")).toHaveCount(0);
  await expect(page.getByRole("link", { name: "My bench" })).toHaveCount(0);
  await page.getByTestId("switcher").click();
  await page.getByTestId("person-wil").click();
  await expect(page.getByTestId("switcher")).toContainText("Wil");
  await expect(page.getByTestId(`clip-${long.id}`)).toBeVisible();
  await expect(page.locator('[data-testid^="pick-up-"]')).toHaveCount(0);
});

test("it is read again by itself, the stills aren't, and nothing is asked while the tab is hidden", async ({ mock, as, page }) => {
  const first = mock.clip("mara", "First", {});
  await as("ines");
  await expect(page.getByTestId(`clip-${first.id}`)).toBeVisible();
  const count = (path: string) => mock.calls.filter((c) => c.path === path).length;
  mock.position("ines", first, 5);
  await expect(page.getByTestId(`pick-up-${first.id}`)).toBeVisible({ timeout: 4000 });
  const second = mock.clip("tomas", "Second", {});
  await expect(page.getByTestId(`clip-${second.id}`)).toBeVisible({ timeout: 11_000 });
  expect(mock.watched.filter((w) => w.clip === first.id && w.file === "still.jpg").length, "one for the row, one for the offer").toBeLessThanOrEqual(2);

  const hide = (hidden: boolean) => page.evaluate((h) => {
    Object.defineProperty(document, "hidden", { configurable: true, get: () => h });
    document.dispatchEvent(new Event("visibilitychange"));
  }, hidden);
  await hide(true);
  await page.waitForTimeout(300);
  const before = mock.calls.length;
  await page.waitForTimeout(4000);
  expect(mock.calls.length).toBe(before);
  const positions = count("/api/positions");
  await hide(false);
  await expect.poll(() => count("/api/positions"), { timeout: 1000 }).toBeGreaterThan(positions);
});

test("older clips come in pages, and none is missed or shown twice", async ({ mock, as, page }) => {
  for (let i = 0; i < 30; i++) mock.clip("mara", `Clip ${i}`, { readyAt: Date.now() - i * 60_000 });
  await as("ines");
  const rows = page.locator('[data-testid^="clip-"]');
  await expect(rows).toHaveCount(12);
  await page.getByRole("button", { name: "Show older clips" }).click();
  await expect(rows).toHaveCount(24);
  mock.clip("mara", "Brand new", {});
  await expect(rows).toHaveCount(25, { timeout: 12_000 });
  await page.getByRole("button", { name: "Show older clips" }).click();
  await expect(rows).toHaveCount(31);
  await expect(page.getByRole("button", { name: "Show older clips" })).toHaveCount(0);
});

test("nobody yet, nobody any more, and the switcher off", async ({ mock, page, as }) => {
  mock.clip("mara", "One", {});
  await page.goto(mock.origins.app);
  await expect(page.getByTestId("switcher")).toBeVisible();
  await page.getByTestId("be-ines").click();
  await expect(page.getByTestId("shelf")).toBeVisible();
  await as("ghost"); // kept from before: this tab is Ines
  await expect(page.getByTestId("shelf")).toBeVisible();
  await page.evaluate(() => sessionStorage.setItem("benchreel-person", "ghost"));
  await page.reload();
  await expect(page.getByTestId("lost")).toBeVisible();
  await page.getByTestId("be-wil").click();
  await expect(page.getByTestId("shelf")).toBeVisible();
  mock.people = false;
  await page.reload();
  await expect(page.getByTestId("switcher-off")).toBeVisible();
});

test("a learner at a maker's address", async ({ as, page }) => {
  await as("ines", "/bench");
  await expect(page.getByTestId("makers-only")).toBeVisible();
});

test("everything is away: the page says so, and comes back by itself", async ({ mock, as, page }) => {
  const clip = mock.clip("mara", "One", {});
  await as("ines");
  await expect(page.getByTestId(`clip-${clip.id}`)).toBeVisible();
  mock.down.video = true;
  await expect(page.getByTestId("shelf-error")).toContainText("The service that keeps clips and positions can't be reached right now.", { timeout: 12_000 });
  await expect(page.getByTestId(`clip-${clip.id}`)).toBeVisible();
  mock.down.video = false;
  await expect(page.getByTestId("shelf-error")).toHaveCount(0, { timeout: 12_000 });
});

test("an API that never answers: given up after 12 s, said, and asked again", async ({ mock, as, page }) => {
  let asked = 0;
  mock.instead = ({ path }) => (path === "/api/shelf" && asked++ === 0 ? "late" : undefined);
  mock.clip("mara", "One", {});
  await as("ines");
  await expect(page.getByTestId("shelf-error")).toContainText("Benchreel isn't answering", { timeout: 14_000 });
  await expect(page.getByTestId("shelf-error")).toHaveCount(0, { timeout: 12_000 });
  expect(asked).toBe(2);
});

test("the last 20 calls, with their traces", async ({ mock, as, page }) => {
  furnish(mock);
  await as("mara");
  for (let i = 0; i < 6; i++) {
    for (const name of ["Upload", "My bench", "Shelf"]) await page.getByRole("link", { name, exact: true }).click();
    await expect(page.getByTestId("shelf").getByRole("heading").first()).toBeAttached();
  }
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log-row")).toHaveCount(20);
  await expect(page.getByTestId("trace-link").first()).toHaveAttribute("href", /^http:\/\/localhost:31130\/trace\/[0-9a-f]{32}$/);
});

for (const theme of ["light", "dark"] as const)
  test(`words can be read and everything can be reached: ${theme}, and nothing sticks out on a phone`, async ({ mock, as, page }) => {
    test.setTimeout(120_000);
    const { long, half } = furnish(mock);
    await page.emulateMedia({ colorScheme: theme, reducedMotion: "reduce" });
    const own = [...mock.clips.values()].find((c) => c.refusal)!;
    const twice = mock.clip("mara", "Done twice");
    twice.run!.qualities.forEach((q) => (q.pieces[1].tries = 2));
    for (const path of ["/", "/upload", "/bench", `/bench/${half.id}`, `/bench/${own.id}`, `/bench/${twice.id}`, `/clips/${long.id}`]) {
      await as("mara", path);
      await page.waitForLoadState("networkidle");
      await page.setViewportSize({ width: 360, height: 740 });
      expect(await page.evaluate(() => document.documentElement.scrollWidth), `${path} at 360 px`).toBeLessThanOrEqual(360);
      await page.setViewportSize({ width: 1280, height: 860 });
      expect(await page.evaluate(contrast), `${path}, ${theme}`).toEqual([]);
      expect(await page.evaluate(nameless), path).toEqual([]);
    }
    // Tab goes through the bar to the first thing on the page, and where it is can be seen.
    await as("mara", "/");
    await expect(page.getByTestId(`clip-${long.id}`)).toBeVisible();
    const seen: string[] = [];
    for (let i = 0; i < 12; i++) {
      await page.keyboard.press("Tab");
      const at = await page.evaluate(() => {
        const e = document.activeElement as HTMLElement;
        const s = getComputedStyle(e);
        return { id: e.dataset.testid ?? e.textContent?.trim() ?? "", visible: (s.outlineStyle !== "none" && parseFloat(s.outlineWidth) >= 2) || s.boxShadow !== "none" };
      });
      expect(at.visible, `focus is visible on ${at.id}`).toBe(true);
      seen.push(at.id);
    }
    expect(seen).toContain("switcher");
    expect(seen).toContain(`clip-${long.id}`);
  });

/** Every piece of text against what is behind it: WCAG AA. Runs in the page. */
function contrast(): string[] {
  const canvas = document.createElement("canvas").getContext("2d", { willReadFrequently: true })!;
  const rgba = (color: string) => {
    canvas.clearRect(0, 0, 1, 1);
    canvas.fillStyle = color;
    canvas.fillRect(0, 0, 1, 1);
    const [r, g, b, a] = canvas.getImageData(0, 0, 1, 1).data;
    return [r, g, b, a / 255];
  };
  const over = (top: number[], under: number[]) => [0, 1, 2].map((i) => top[i] * top[3] + under[i] * (1 - top[3])).concat(1);
  const light = (c: number[]) => {
    const [r, g, b] = c.slice(0, 3).map((v) => v / 255).map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  };
  const wrong = new Set<string>();
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  while (walker.nextNode()) {
    const e = walker.currentNode.parentElement!;
    const text = walker.currentNode.textContent!.trim();
    if (!text || !e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) || e.closest("script,style,:disabled,.sr-only")) continue;
    const layers: number[][] = [];
    for (let p: HTMLElement | null = e; p; p = p.parentElement) layers.push(rgba(getComputedStyle(p).backgroundColor));
    const back = layers.reverse().reduce((under, top) => over(top, under), [255, 255, 255, 1]);
    const style = getComputedStyle(e);
    const front = over(rgba(style.color), back);
    const [a, b] = [light(front), light(back)].sort((x, y) => y - x);
    const large = parseFloat(style.fontSize) >= 24 || (parseFloat(style.fontSize) >= 18.66 && Number(style.fontWeight) >= 700);
    if ((a + 0.05) / (b + 0.05) < (large ? 3 : 4.5)) wrong.add(`${text.slice(0, 30)}: ${((a + 0.05) / (b + 0.05)).toFixed(2)}`);
  }
  return [...wrong];
}

/** Controls a screen reader couldn't name. Runs in the page. */
function nameless(): string[] {
  return [...document.querySelectorAll<HTMLElement>("a[href], button, input:not([type=hidden]), video")]
    .filter((e) => e.checkVisibility() && !e.closest("[aria-hidden=true]"))
    .filter((e) => !(e.getAttribute("aria-label") || e.textContent?.trim() || (e as HTMLInputElement).labels?.length))
    .map((e) => e.outerHTML.slice(0, 120));
}
