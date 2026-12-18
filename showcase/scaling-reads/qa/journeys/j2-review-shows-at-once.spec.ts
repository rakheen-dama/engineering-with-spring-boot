import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { booksAgree, copies, newProduct, openProduct, queries, read, sendReview } from "../support/thistlewick";

// ACCEPTANCE.md J2. A review shows up at once, everywhere.

test("J2 a review shows up at once, everywhere", async ({ page, browser, request }) => {
  const api = new Api(request);
  const product = await newProduct(api, "J2");
  const bob = await (await browser.newContext()).newPage();
  let version = 0;
  let before = 0;

  await test.step("1. alice and bob have it open, all 8 copies hold version n", async () => {
    await openProduct(page, product, "alice");
    await openProduct(bob, product, "bob");
    version = (await read(api, product)).product.version;
    const held = await copies(api, product);
    expect(held).toHaveLength(8);
    expect(held.every((c) => c.holds === "page" && c.version === version)).toBe(true);
    before = queries();
  });

  const comment = "It has outlived two pairs of gloves.";
  await test.step("2. alice sends 4 stars and a comment", async () => {
    const answer = await sendReview(page, 4, comment);
    expect(answer.status()).toBe(201);
    const saved = await answer.json();
    expect(saved).toMatchObject({ version: version + 1, showsEverywhere: true, reviews: 1 });
    expect(saved.facts[0].text).toContain("8 of 8 copies marked");
  });

  await test.step("3. Right after the answer, 40 of 40 reads show it", async () => {
    for (let i = 0; i < 40; i++) {
      const now = await read(api, product);
      expect(now.product.version).toBe(version + 1);
      expect(now.product.newest[0]).toMatchObject({ shopper: "alice", comment });
    }
    expect(queries() - before).toBe(1);
    await expect(page.getByTestId("review-comment").first()).toHaveText(comment);
    await expect(page.getByTestId("version")).toHaveAttribute("data-version", String(version + 1));
  });

  await test.step("4. bob sees it within 3 s without a reload, and so does the list", async () => {
    await expect(bob.locator('[data-testid="review"][data-shopper="alice"]')).toBeVisible({ timeout: 3_000 });
    let row: { rating: number; reviews: number } | undefined;
    for (let after: string | null = ""; after !== null && !row; ) {
      const list: { products: { id: number; rating: number; reviews: number }[]; next: string | null } = await api.get(`/api/products?category=hand-tools&limit=100${after && `&after=${after}`}`);
      row = list.products.find((p) => p.id === product);
      after = list.next;
    }
    expect(row).toMatchObject({ rating: 4, reviews: 1 });
  });

  await test.step("5. alice sends the same review again: counted once", async () => {
    const again = await api.put(`/api/products/${product}/reviews/alice`, { rating: 4, comment });
    expect(again).toMatchObject({ rating: 4, reviews: 1 });
    expect((await read(api, product)).product).toMatchObject({ rating: 4, reviews: 1 });
  });

  await test.step("6. The shopkeeper changes the price: 40 of 40 reads show it", async () => {
    await page.goto("/#/stockroom");
    await page.getByTestId("price-product").fill(String(product));
    await page.getByTestId("price-new").fill("12.75");
    await page.getByTestId("change").click();
    await expect(page.getByTestId("price-said")).toHaveText(`Product ${product} costs £12.75 now.`);
    for (let i = 0; i < 40; i++) expect((await read(api, product)).product.price).toBe(12.75);
    await expect(bob.getByTestId("price")).toHaveText("£12.75", { timeout: 3_000 });
  });

  await bob.context().close();
  await booksAgree(api, product);
});
