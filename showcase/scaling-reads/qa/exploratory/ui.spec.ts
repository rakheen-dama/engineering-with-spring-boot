import { expect, test, type Page } from "@playwright/test";
import { Api } from "../support/api";
import { become, booksAgree, newProduct, openProduct, read, TROWEL } from "../support/thistlewick";

// What people really do to the shop. npx playwright test -c exploratory/playwright.config.ts

const watch = (page: Page) => {
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(String(e)));
  return errors;
};

test("double click on Send: one review sent, counted once", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request), product = await newProduct(api, "ui-dbl");
  let sent = 0;
  page.on("request", (r) => { if (r.method() === "PUT") sent++; });
  await openProduct(page, product, "alice");
  await expect(page.getByTestId("send-review")).toBeDisabled(); // no stars yet
  await page.getByTestId("stars-5").check({ force: true });
  await page.getByTestId("send-review").dblclick();
  await expect(page.getByTestId("review-said")).toHaveText("It is in. Everybody sees it now.");
  expect((await booksAgree(api, product)).reviews).toBe(1);
  expect(sent).toBeLessThanOrEqual(2);
  expect(errors).toEqual([]);
});

test("a review is the shopper's own: switch, change, come back", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request), product = await newProduct(api, "ui-own");
  await api.put(`/api/products/${product}/reviews/alice`, { rating: 2, comment: "Bent." });
  await openProduct(page, product, "alice");
  await expect(page.getByTestId("comment")).toHaveValue("Bent.");
  await become(page, "bob");
  await expect(page.getByTestId("comment")).toHaveValue("");
  await become(page, "alice");
  await expect(page.getByTestId("send-review")).toHaveText("Change your review");
  await page.getByTestId("comment").fill("They sent a new one.");
  await page.getByTestId("send-review").click();
  await expect(page.getByTestId("review-comment")).toHaveText(["They sent a new one."]);
  expect((await booksAgree(api, product)).reviews).toBe(1);
  expect(errors).toEqual([]);
});

test("markup in a review or a name is only text", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request);
  const evil = `<img src=x onerror="window.hit=1">`;
  const product = await newProduct(api, "ui-markup");
  await api.put(`/api/products/${product}/reviews/mallory`, { rating: 1, comment: evil });
  await openProduct(page, product, "alice");
  await expect(page.getByTestId("review-comment")).toHaveText(evil);
  expect(await page.evaluate(() => (window as unknown as { hit?: number }).hit)).toBeUndefined();
  expect(errors).toEqual([]);
});

test("older reviews follow the newest five without a gap or a repeat", async ({ page }) => {
  await openProduct(page, TROWEL, "alice");
  await page.getByTestId("older-reviews").click();
  await expect(page.getByTestId("review")).toHaveCount(15);
  const shoppers = await page.getByTestId("review").evaluateAll((all) => all.map((r) => r.getAttribute("data-shopper")));
  expect(new Set(shoppers).size).toBe(15);
});

test("behind the scenes open: the end of every screen can still be reached", async ({ page }) => {
  await page.goto("/#/catalogue");
  await page.getByTestId("behind-the-scenes-toggle").click();
  const hidden = () => page.evaluate(() => {
    window.scrollTo(0, document.documentElement.scrollHeight);
    const panel = document.querySelector("[data-testid=behind-the-scenes]")!.getBoundingClientRect();
    return Math.max(0, Math.round(document.querySelector("main")!.getBoundingClientRect().bottom - panel.top));
  });
  for (const [screen, there] of [["catalogue", "show-more"], [`product?id=${TROWEL}`, "older-reviews"], ["stockroom", "change"], ["visitors", "visitors-run"]]) {
    await page.goto(`/#/${screen}`);
    await expect(page.getByTestId(there)).toBeVisible();
    await expect(page.getByTestId("request-log-row").first()).toBeVisible();
    expect.soft(await hidden(), `${screen}: pixels of it that stay under the panel`).toBe(0);
  }
});

test("a product that doesn't exist says so", async ({ page }) => {
  await page.goto("/#/product?id=999999999");
  await expect(page.getByTestId("error-banner")).toContainText("404");
});

test("keyboard only: stars, words, send", async ({ page, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-keys");
  await openProduct(page, product, "carol");
  await page.getByTestId("stars-1").focus();
  for (let i = 0; i < 3; i++) await page.keyboard.press("ArrowRight");
  await page.keyboard.press("Tab");
  await expect(page.getByTestId("comment")).toBeFocused();
  await page.keyboard.type("Good.");
  await page.keyboard.press("Tab");
  await expect(page.getByTestId("send-review")).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("review-said")).toBeVisible();
  expect((await read(api, product)).product).toMatchObject({ rating: 4, reviews: 1 });
});

test("both themes: remembered, and text keeps its contrast; screenshots", async ({ page }) => {
  const low: string[] = [];
  const screens: [string, string[]][] = [
    ["catalogue", ["product-name", "product-rating", "product-price", "order", "system-health"]],
    [`product?id=${TROWEL}`, ["price", "rating", "version", "description", "older-reviews"]],
    ["stockroom", ["add", "price-product"]],
    ["visitors", ["visitors-notice", "visitors-run"]],
  ];
  for (const theme of ["light", "dark"]) {
    for (const [screen, ids] of screens) {
      await page.goto(`/#/${screen}`);
      if ((await page.locator("html").getAttribute("data-theme")) !== theme) await page.getByTestId("theme-toggle").click();
      await page.reload();
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      for (const id of ids) {
        const ratio = await page.getByTestId(id).first().evaluate((el) => {
          const ctx = document.createElement("canvas").getContext("2d", { willReadFrequently: true })!;
          const chain: Element[] = [];
          for (let n: Element | null = el; n; n = n.parentElement) chain.unshift(n);
          ctx.fillStyle = "#fff"; ctx.fillRect(0, 0, 1, 1);
          for (const n of chain) { ctx.fillStyle = getComputedStyle(n).backgroundColor; ctx.fillRect(0, 0, 1, 1); }
          const lum = () => { const [r, g, b] = [...ctx.getImageData(0, 0, 1, 1).data].map((v) => v / 255).map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
          const back = lum(); ctx.fillStyle = getComputedStyle(el).color; ctx.fillRect(0, 0, 1, 1); const text = lum();
          return (Math.max(back, text) + 0.05) / (Math.min(back, text) + 0.05);
        });
        if (ratio < 4.5) low.push(`${theme} ${id} ${ratio.toFixed(2)}`);
      }
      await page.screenshot({ path: `${test.info().outputDir}/${theme}-${screen.split("?")[0]}.png`, fullPage: true });
    }
  }
  console.log(`  below 4.5:1: ${low.join(", ") || "none"}`);
  expect(low).toEqual([]);
});
