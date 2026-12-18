import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { booksAgree, queries, read } from "../support/thistlewick";

// ACCEPTANCE.md J1. Browse and read.

test("J1 browse and read", async ({ page, request }) => {
  const api = new Api(request);
  const name = `J1 ${Date.now().toString(36)}`;
  let product = 0;

  await test.step("1. 24 products, best first; Show more brings 24 others", async () => {
    await page.goto("/#/catalogue");
    await page.getByTestId("category-hand-tools").click();
    await page.getByTestId("order").selectOption("rating");
    const rows = page.getByTestId("product-row");
    await expect(rows).toHaveCount(24);
    await page.getByTestId("show-more").click();
    await expect(rows).toHaveCount(48);
    const seen = await rows.evaluateAll((all) => all.map((row) => ({
      id: row.getAttribute("data-product-id"),
      rating: Number(row.querySelector("[data-testid=product-rating]")!.textContent!.match(/^[\d.]+/)![0]),
    })));
    expect(new Set(seen.map((s) => s.id)).size, "none twice").toBe(48);
    expect(seen.map((s) => s.rating)).toEqual([...seen.map((s) => s.rating)].sort((a, b) => b - a));
  });

  await test.step("2. The shopkeeper adds a product; prices that make no sense are refused", async () => {
    await page.getByTestId("nav-stockroom").click();
    const fill = async (price: string, sku: string) => {
      await page.getByTestId("new-name").fill(name);
      await page.getByTestId("new-sku").fill(sku);
      await page.getByTestId("new-price").fill(price);
      await page.getByTestId("new-description").fill("Added by journey J1.");
      const answer = page.waitForResponse((r) => r.request().method() === "POST" && r.url().endsWith("/api/products"));
      await page.getByTestId("add").click();
      return answer;
    };
    const sku = name.replace(" ", "-");
    for (const price of ["-1", "1.999"]) {
      const refused = await fill(price, sku);
      expect(refused.status()).toBe(400);
      expect((await refused.json()).errors[0].field).toBe("price");
      await expect(page.getByTestId("new-price")).toHaveAttribute("aria-invalid", "true");
    }
    const listed = async () => {
      const found: { id: number; name: string; price: number; reviews: number }[] = [];
      let after: string | null = "";
      while (after !== null) {
        const list: { products: typeof found; next: string | null } = await api.get(`/api/products?category=hand-tools&order=price&limit=100${after && `&after=${after}`}`);
        found.push(...list.products.filter((p) => p.name === name));
        after = list.next;
      }
      return found;
    };
    expect(await listed(), "nothing was added").toEqual([]);

    expect((await fill("24.50", sku)).status()).toBe(201);
    product = Number(await page.getByTestId("added").getAttribute("data-product-id"));
    expect(await listed()).toMatchObject([{ id: product, name, price: 24.5, reviews: 0 }]);

    await page.goto("/#/catalogue?category=hand-tools&order=price");
    const row = page.locator(`[data-testid="product-row"][data-product-id="${product}"]`);
    while ((await row.count()) === 0) {
      const shown = await page.getByTestId("product-row").count();
      await page.getByTestId("show-more").click();
      await expect.poll(() => page.getByTestId("product-row").count()).toBeGreaterThan(shown);
    }
    await expect(row.getByTestId("product-rating")).toHaveText("no reviews");
    await expect(row.getByTestId("product-price")).toHaveText("£24.50");
  });

  await test.step("3. The first read rebuilds the page with 1 query, the next 20 come from the cache", async () => {
    const before = queries();
    await page.getByTestId("behind-the-scenes-toggle").click();
    const first = page.waitForResponse((r) => r.url().endsWith(`/api/products/${product}`));
    await page.locator(`[data-testid="product-row"][data-product-id="${product}"]`).click();
    const opened = await (await first).json();
    expect(opened.served.from).toBe("rebuilt");
    expect(opened.facts[0].text).toContain("You rebuilt it: 1 query");
    await expect(page.getByTestId("product-title")).toHaveText(name);
    for (let i = 0; i < 20; i++) {
      const again = await read(api, product);
      expect(again.served).toMatchObject({ from: "cache", queries: 0 });
    }
    await expect(page.getByTestId("fact-cache")).toContainText("From the cache");
    expect(queries() - before).toBe(1);
  });

  await booksAgree(api, product);
});
