import { expect, test, type Page } from "@playwright/test";
import { Api } from "../support/api";
import { become, booksAgree, containers, newProduct, openProduct, read, ready, sendReview, sql } from "../support/thistlewick";

// More of what people do, and what they are told when a store is away. npx playwright test -c exploratory/playwright.config.ts mischief

const watch = (page: Page) => {
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(String(e)));
  return errors;
};
const review = (api: Api, product: number, who: string, comment = who) => api.put(`/api/products/${product}/reviews/${who}`, { rating: 4, comment });

test("older reviews are open, others arrive: none disappears from the list", async ({ page, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-gap");
  for (let i = 1; i <= 12; i++) await review(api, product, `early-${i}`);
  await openProduct(page, product, "alice");
  await page.getByTestId("older-reviews").click();
  await expect(page.getByTestId("review")).toHaveCount(12);
  for (let i = 1; i <= 4; i++) await review(api, product, `late-${i}`);
  await expect(page.locator('[data-testid=review][data-shopper="late-4"]')).toBeVisible();
  const shown = await page.getByTestId("review").evaluateAll((all) => all.map((r) => r.getAttribute("data-shopper")));
  const missing = [...Array.from({ length: 12 }, (_, i) => `early-${i + 1}`), ...Array.from({ length: 4 }, (_, i) => `late-${i + 1}`)].filter((s) => !shown.includes(s));
  await page.screenshot({ path: test.info().outputPath("gap.png"), fullPage: true });
  const offered = await page.getByTestId("older-reviews").count();
  console.log(`  shown ${shown.length} of 16, missing ${missing.join(", ") || "none"}; "Older reviews" offered: ${offered}`);
  expect(missing).toEqual([]);
});

test("older reviews are on their way while more arrive than the page shows: no gap, and nothing left out", async ({ page, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-late-gap");
  for (let i = 1; i <= 12; i++) await review(api, product, `early-${i}`);
  await openProduct(page, product, "alice");
  let letGo = () => {};
  const held = new Promise<void>((r) => (letGo = r));
  let arrived = false;
  await page.route("**/reviews?before=*", async (route) => { if (!arrived) { arrived = true; const answer = await route.fetch(); await held; await route.fulfill({ response: answer }); } else await route.continue(); });
  await page.getByTestId("older-reviews").click();
  await expect.poll(() => arrived).toBe(true);
  for (let i = 1; i <= 8; i++) await review(api, product, `late-${i}`);
  await expect(page.locator('[data-testid=review][data-shopper="late-8"]')).toBeVisible();
  letGo();
  await page.waitForTimeout(500);       // the late answer is in, and must change nothing
  const button = page.getByTestId("older-reviews");
  for (let i = 0; i < 4 && (await button.count()) > 0; i++) { const n = await page.getByTestId("review").count(); await button.click(); await expect.poll(() => page.getByTestId("review").count()).toBeGreaterThan(n); }
  const shown = await page.getByTestId("review").evaluateAll((all) => all.map((r) => r.getAttribute("data-shopper")));
  console.log(`  shown ${shown.length} of 20`);
  expect(shown).toEqual([...Array.from({ length: 8 }, (_, i) => `late-${8 - i}`), ...Array.from({ length: 12 }, (_, i) => `early-${12 - i}`)]);
});

test("the name is switched while a review is on its way", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request), product = await newProduct(api, "ui-switch");
  await openProduct(page, product, "alice");
  await page.route("**/reviews/alice", async (r) => { if (r.request().method() === "PUT") await new Promise((f) => setTimeout(f, 1500)); await r.continue(); });
  await page.getByTestId("stars-2").check({ force: true });
  await page.getByTestId("comment").fill("From alice.");
  await page.getByTestId("send-review").click();
  await become(page, "bob");
  await expect(page.getByTestId("review-comment")).toHaveText(["From alice."], { timeout: 6000 });
  await expect(page.getByTestId("comment")).toHaveValue("");
  await expect(page.getByTestId("send-review")).toBeDisabled();
  expect((await read(api, product)).product.newest.map((r) => r.shopper)).toEqual(["alice"]);
  expect((await booksAgree(api, product)).reviews).toBe(1);
  expect(errors).toEqual([]);
});

test("reload and back while a review is on its way; sent again it counts once", async ({ page, request }) => {
  const errors = watch(page), api = new Api(request), product = await newProduct(api, "ui-reload");
  await page.goto("/#/catalogue");
  await openProduct(page, product, "alice");
  await page.getByTestId("stars-5").check({ force: true });
  await page.getByTestId("comment").fill("Once.");
  await page.getByTestId("send-review").click({ noWaitAfter: true });
  await page.reload();
  await expect(page.getByTestId("comment")).toHaveValue("Once.");
  await page.getByTestId("send-review").click();
  await expect(page.getByTestId("review-said")).toBeVisible();
  await page.goBack();
  await page.goForward();
  await expect(page.getByTestId("review")).toHaveCount(1);
  expect((await booksAgree(api, product)).reviews).toBe(1);
  expect(errors).toEqual([]);
});

test("two tabs, one shopper: both end up with the last words", async ({ page, context, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-tabs"), other = await context.newPage();
  await openProduct(page, product, "alice");
  await openProduct(other, product, "alice");
  expect((await sendReview(page, 5, "first tab")).status()).toBe(201);
  expect((await sendReview(other, 1, "second tab")).status()).toBe(200);
  for (const tab of [page, other]) await expect(tab.getByTestId("review-comment")).toHaveText(["second tab"], { timeout: 5000 });
  expect((await booksAgree(api, product)).reviews).toBe(1);
});

test("phone: long names and words stay inside, in both themes", async ({ page, request }) => {
  await page.setViewportSize({ width: 360, height: 740 });
  const api = new Api(request);
  const long = "W".repeat(150);
  const added = await api.post<{ product: { id: number } }>("/api/products", { sku: `L${Date.now()}`.padEnd(40, "X"), name: `${long}${Date.now()}`, description: long.repeat(8), price: 99999.99, category: "soil-and-feed" });
  const product = added.product.id;
  await review(api, product, "w".repeat(40), "W".repeat(1000));
  const wide: string[] = [];
  for (const screen of [`product?id=${product}`, "catalogue?category=soil-and-feed&order=rating", "stockroom", "visitors"]) {
    await page.goto(`/#/${screen}`);
    await page.waitForTimeout(700);
    const over = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    await page.screenshot({ path: test.info().outputPath(`phone-${screen.split("?")[0]}.png`), fullPage: true });
    if (over > 0) wide.push(`${screen}: ${over} px`);
  }
  expect(wide).toEqual([]);
});

test("strange addresses", async ({ page }) => {
  for (const id of ["", "abc", "1/check", "1/copies", "-1", "1%2Fcheck", "999999999999999999999"]) {
    const errors = watch(page);
    await page.goto(`/#/product?id=${id}`);
    await page.reload();
    await page.waitForTimeout(500);
    const said = (await page.getByTestId("error-banner").allTextContents()).join(" | ");
    console.log(`  id=${id}: ${said.slice(0, 130) || "(nothing)"} ${errors.length ? `PAGE ERROR ${errors[0].slice(0, 100)}` : ""}`);
    expect.soft(errors, id).toEqual([]);
    expect.soft(said, id).not.toBe("");
  }
});

test("prices as people type them", async ({ page, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-price", 10);
  await page.goto("/#/stockroom");
  await page.getByTestId("price-product").fill(String(product));
  const taken: string[] = [];
  for (const typed of ["1,005.50", "£5", "0x10", "1e3", "0b11", "5.005", "-5", "", "  ", "٣", "12.", ".5", " 7 "]) {
    await page.getByTestId("price-new").fill(typed);
    const answer = page.waitForResponse((r) => r.url().endsWith("/price"));
    await page.getByTestId("change").click();
    const status = (await answer).status();
    const now = sql(`SELECT price FROM products WHERE id = ${product}`);
    if (status === 200) taken.push(`"${typed}" → ${now}`);
    else await expect(page.getByTestId("price-error")).toBeVisible();
  }
  console.log(`  taken: ${taken.join(", ")}`);
  expect(taken.filter((t) => /0x|0b/.test(t))).toEqual([]);
});

test("Redis frozen: what the shopper reads is true", async ({ page, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-redis");
  await openProduct(page, product, "alice");
  containers.pause("redis");
  try {
    expect((await sendReview(page, 4, "While Redis slept.")).status()).toBe(201);
    await expect(page.getByTestId("review-said")).toContainText("may take a few seconds");
    await expect(page.getByTestId("review-comment")).toHaveText(["While Redis slept."]);
    await expect(page.getByTestId("system-health")).toContainText("cache away", { timeout: 5000 });
  } finally { containers.unpause("redis"); }
  await expect(page.getByTestId("system-health")).toHaveText("all services up", { timeout: 8000 });
});

test("Postgres stopped: what the shopper reads is true, and the words stay in the form", async ({ page, request }) => {
  const api = new Api(request), product = await newProduct(api, "ui-postgres");
  await openProduct(page, product, "alice");
  await read(api, product);
  containers.stop("postgres");
  try {
    expect((await sendReview(page, 4, "Kept words.")).status()).toBe(503);
    const said = await page.getByTestId("review-error").textContent();
    await expect(page.getByTestId("comment")).toHaveValue("Kept words.");
    await expect(page.getByTestId("system-health")).toContainText("database down", { timeout: 8000 });
    await expect(page.getByTestId("product-title")).toBeVisible();
    await page.goto("/#/catalogue?category=seeds");
    await expect(page.getByTestId("error-banner").first()).toBeVisible({ timeout: 8000 });
    console.log(`  review: ${said}\n  list: ${await page.getByTestId("error-banner").first().textContent()}`);
    await page.screenshot({ path: test.info().outputPath("postgres-away.png"), fullPage: true });
  } finally { containers.start("postgres"); }
  await expect.poll(ready, { timeout: 60_000 }).toBe(true);
  await page.goto(`/#/product?id=${product}`);
  expect((await sendReview(page, 4, "Kept words.")).status()).toBe(201);
  await booksAgree(api, product);
});
