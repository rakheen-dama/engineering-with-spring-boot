import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { booksAgree, containers, letIn, metric, newProduct, notes, openProduct, read, sendReview, sql, tally } from "../support/thistlewick";

// ACCEPTANCE.md J6. Redis dies under load, then freezes.

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

test("J6 Redis dies under load, then freezes", async ({ page, browser, request }) => {
  const api = new Api(request);
  const product = await newProduct(api, "J6");
  const refusedBefore = await metric("hikaricp_connections_timeout_total");

  await test.step("1. to 3. killed under 200 reads a second, and back", async () => {
    const run = await letIn(page, product, { readsPerSecond: 200, seconds: 60, share: 50, reviewEverySeconds: 2 });
    const started = Date.now();
    await wait(10_000);
    containers.kill("redis");
    let most = 0;
    try {
      await expect(page.getByTestId("system-health")).toContainText("cache away", { timeout: 5_000 });
      while (Date.now() - started < 30_000) {
        most = Math.max(most, Number(sql("SELECT count(*) FROM pg_stat_activity WHERE state = 'active' AND query LIKE '%/* product-page */%' AND pid <> pg_backend_pid()")));
        most = Math.max(most, await metric("thistlewick_database_reads"));
      }
    } finally {
      containers.start("redis");
    }
    await containers.healthy("redis");
    const healthy = Date.now();
    await eventually(async () => (await read(api, product)).served.from === "cache", 5_000, "answers come from the cache again");
    console.log(`  from the cache again ${Date.now() - healthy} ms after Redis was healthy; at most ${most} reads at the database at once`);
    expect(most).toBeLessThanOrEqual(14);

    const t = await tally(page, api, run, 60);
    expect(t.answered).toBe(12_000);
    expect(t.told.error).toBe(0);
    expect(t.told.busy).toBeLessThanOrEqual(120);
    expect(t.olderThanConfirmed).toBe(0);
    expect(await metric("hikaricp_connections_timeout_total"), "nobody waited in vain for a connection").toBe(refusedBefore);
    expect(t.reviewsConfirmed).toBe(30);
    expect((await booksAgree(api, product)).reviews).toBe(30);
    await expect(page.getByTestId("system-health")).toHaveText("all services up");
  });

  const frozen = await newProduct(api, "J6-frozen");
  const comment = "Written while Redis was frozen.";
  const bob = await (await browser.newContext()).newPage();
  try {
    await test.step("4. Redis freezes; alice reviews a cached product", async () => {
      await openProduct(page, frozen, "alice");
      expect((await read(api, frozen)).served.from).toBe("cache");
      containers.pause("redis");
      const asked = Date.now();
      const answer = await sendReview(page, 5, comment);
      const took = Date.now() - asked;
      console.log(`  review saved in ${took} ms with Redis frozen`);
      expect(answer.status()).toBe(201);
      expect(took).toBeLessThan(2_000);
      await expect(page.getByTestId("review-said")).toContainText("may take a few seconds");
      expect(notes()).toBe(1);
      for (let i = 0; i < 10; i++) expect((await read(api, frozen)).product.newest[0]).toMatchObject({ comment });
      await openProduct(bob, frozen, "bob");
      await expect(bob.getByTestId("review-comment").first()).toHaveText(comment);
    });
  } finally {
    containers.unpause("redis");
  }

  await test.step("5. It thaws: no old page comes back", async () => {
    const thawed = Date.now();
    let noteGone = 0;
    while (Date.now() - thawed < 10_000) {
      expect((await read(api, frozen)).product.newest[0]).toMatchObject({ comment });
      if (!noteGone && notes() === 0) noteGone = Date.now() - thawed;
    }
    console.log(`  the note was gone after ${noteGone} ms`);
    expect(noteGone).toBeGreaterThan(0);
    expect(noteGone).toBeLessThanOrEqual(5_000);
    await bob.context().close();
    await booksAgree(api, frozen);
  });
});
