import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { booksAgree, letIn, newProduct, notes, queries, tally } from "../support/thistlewick";

// ACCEPTANCE.md J5. Reviews while everybody is reading.

test("J5 reviews while everybody is reading", async ({ page, request }) => {
  const api = new Api(request);
  const product = await newProduct(api, "J5");
  const before = (await booksAgree(api, product)).reviews;
  const queriesBefore = queries();

  const run = await letIn(page, product, { readsPerSecond: 200, seconds: 20, reviewEverySeconds: 1 });
  const t = await tally(page, api, run, 45);

  expect(t.told.cache + t.told.waited + t.told.rebuilt).toBe(4_000);
  expect(t.errors).toEqual({});
  expect(t.olderThanConfirmed).toBe(0);
  const made = queries() - queriesBefore;
  console.log(`  ${made} queries for 4,000 reads`);
  expect(made).toBeGreaterThanOrEqual(1);
  expect(made).toBeLessThanOrEqual(41);

  expect(t.reviewsConfirmed).toBe(20);
  expect((await booksAgree(api, product)).reviews).toBe(before + 20);
  expect(notes()).toBe(0);
});
