import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { booksAgree, copies, letIn, queries, read, tally, TROWEL } from "../support/thistlewick";

// ACCEPTANCE.md J3. A hot page expires, and 300 people want it.

test("J3 a hot page expires, and 300 people want it", async ({ page, request }) => {
  const api = new Api(request);

  await test.step("1. Read the trowel once, and wait until no copy is left", async () => {
    await read(api, TROWEL);
    const started = Date.now();
    await eventually(async () => (await copies(api, TROWEL)).every((c) => c.holds === "nothing"), 67_000, "every copy has expired");
    console.log(`  gone after ${Math.round((Date.now() - started) / 1000)} s`);
  });

  await test.step("2. 300 at once: one of them rebuilds it", async () => {
    const before = queries();
    const run = await letIn(page, TROWEL, { visitors: 300 });
    const t = await tally(page, api, run);
    expect(t.told.cache + t.told.waited + t.told.rebuilt).toBe(300);
    expect(t.told.rebuilt).toBe(1);
    expect(Object.keys(t.versions), "all the same version").toHaveLength(1);
    expect(queries() - before).toBe(1);
  });

  await test.step("3. And again: 300 from the cache", async () => {
    const before = queries();
    const run = await letIn(page, TROWEL, { visitors: 300 });
    const t = await tally(page, api, run);
    expect(t.told.cache).toBe(300);
    expect(queries() - before).toBe(0);
  });

  await booksAgree(api, TROWEL);
});
