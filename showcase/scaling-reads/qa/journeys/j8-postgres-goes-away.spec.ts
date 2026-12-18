import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { become, booksAgree, containers, copies, newProduct, openProduct, probe, read } from "../support/thistlewick";

// ACCEPTANCE.md J8. Postgres goes away.

test("J8 Postgres goes away", async ({ page, request }) => {
  const api = new Api(request);
  const a = await newProduct(api, "J8-A");
  const b = await newProduct(api, "J8-B");
  const startedAt = containers.startedAt("app");
  const review = { rating: 4, comment: "Sent twice, counted once." };

  await openProduct(page, a, "alice");
  await read(api, a);
  containers.stop("postgres");
  const gone = Date.now();
  try {
    await test.step("2. Cached pages go on, everything else says why not", async () => {
      for (let i = 0; i < 20; i++) expect((await read(api, a)).served.from).toBe("cache");

      const asked = Date.now();
      const miss = await api.call("GET", `/api/products/${b}`);
      const took = Date.now() - asked;
      expect(miss.status()).toBe(503);
      expect((await miss.json()).code).toBe("database-unavailable");
      console.log(`  a page that isn't cached: 503 after ${took} ms`);
      expect(took).toBeLessThan(5_000);

      const refused = await api.call("PUT", `/api/products/${a}/reviews/alice`, review);
      expect(refused.status()).toBe(503);
      expect((await copies(api, a)).every((c) => c.holds === "page" && c.version === 1), "it is in no copy").toBe(true);
      expect((await read(api, a)).product.reviews).toBe(0);

      expect(await probe("traffic")).toBe("UP");
      expect(await probe("readiness")).toBe("DOWN");
      await expect(page.getByTestId("system-health")).toContainText("database down");
      await page.goto(`/#/product?id=${b}`);
      await expect(page.getByTestId("error-banner-detail")).toHaveText("the database is unavailable");
      expect(Date.now() - gone, "or A might have expired").toBeLessThan(40_000);
    });
  } finally {
    containers.start("postgres");
  }

  await test.step("3. It comes back by itself", async () => {
    await expect(page.getByTestId("product-title")).toContainText("J8-B", { timeout: 60_000 });
    await become(page, "alice");
    const saved = await eventually(async () => {
      const answer = await api.call("PUT", `/api/products/${a}/reviews/alice`, review);
      return answer.ok() && answer;
    }, 10_000, "the same review goes through");
    expect(saved.status()).toBe(201);
    await read(api, a);
    expect((await booksAgree(api, a)).reviews).toBe(1);
    await booksAgree(api, b);
    expect(containers.startedAt("app"), "nothing was restarted").toBe(startedAt);
    expect(containers.restarts("app")).toBe(0);
  });
});
