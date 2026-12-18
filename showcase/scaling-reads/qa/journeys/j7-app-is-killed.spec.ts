import { expect, test } from "@playwright/test";
import { Api, eventually } from "../support/api";
import { booksAgree, containers, copies, newProduct, notes, queries, read, ready, redis, sql } from "../support/thistlewick";

// ACCEPTANCE.md J7. The app is killed in the middle: of a write, then of a rebuild.

/** The very first read the new process answers: refused connections aren't reads. */
async function firstRead(url: string) {
  const until = Date.now() + 60_000;
  while (Date.now() < until) {
    const asked = Date.now();
    try {
      const response = await fetch(url, { signal: AbortSignal.timeout(10_000) });
      return { status: response.status, body: await response.json(), took: Date.now() - asked };
    } catch {
      await new Promise((r) => setTimeout(r, 100));
    }
  }
  throw new Error("the app didn't answer within 60 s");
}

test("J7 the app is killed in the middle", async ({ request, baseURL }) => {
  const api = new Api(request);
  const url = (product: number) => new URL(`/api/products/${product}`, baseURL).href;

  const reviewed = await newProduct(api, "J7-write");
  let firstReadAt = 0;
  await test.step("1. A write: alice's review is saved, the app dies before the cache knows", async () => {
    await read(api, reviewed);
    firstReadAt = Date.now();
    expect((await copies(api, reviewed)).every((c) => c.holds === "page" && c.version === 1)).toBe(true);
    containers.pause("redis");
    try {
      const saved = await api.call("PUT", `/api/products/${reviewed}/reviews/alice`, { rating: 5, comment: "Saved in time." });
      expect(saved.status()).toBe(201);
      containers.kill("app");
      expect(sql(`SELECT count(*) FROM reviews WHERE product_id = ${reviewed} AND shopper = 'alice'`)).toBe("1");
      expect(notes()).toBe(1);
    } finally {
      containers.unpause("redis");
      containers.start("app");
    }
  });

  await test.step("2. The very first read of the new process shows it", async () => {
    const first = await firstRead(url(reviewed));
    const after = Math.round((Date.now() - firstReadAt) / 1000);
    console.log(`  first read ${after} s after the page was cached: ${first.status}, version ${first.body.product?.version}, ${first.body.served?.from}`);
    expect(after, "or the old page would have expired by itself, which proves nothing").toBeLessThan(50);
    expect(first.status).toBe(200);
    expect(first.body.product.newest[0]).toMatchObject({ shopper: "alice", comment: "Saved in time." });
    await eventually(async () => notes() === 0, 5_000, "the note is gone");
    await eventually(ready, 60_000, "the app is healthy");
    await booksAgree(api, reviewed);
  });

  const unread = await newProduct(api, "J7-rebuild");
  let before = 0;
  await test.step("3. A rebuild: the app dies while it holds the product's turn", async () => {
    await eventually(async () => (await api.get("/api/system/health")).services.cache === "UP", 10_000, "the cache is in use");
    before = queries();
    containers.pause("postgres");
    try {
      const lost = fetch(url(unread)).catch(() => null);
      const until = Date.now() + 5_000;
      let held = false;
      while (!held && Date.now() < until) {
        await new Promise((r) => setTimeout(r, 10)); // docker blocks this process: without a pause the read is never sent
        held = redis("EXISTS", `product:${unread}:rebuild`) === "1";
      }
      expect(held, "the rebuild has its turn").toBe(true);
      containers.kill("app");
      await lost;
    } catch (e) {
      containers.start("app"); // or every later journey would fail too
      throw e;
    } finally {
      containers.unpause("postgres");
    }
    // The dead app's statement is still in the thawed server's socket: it runs, for nobody, and is counted.
    let nobodys: number;
    try {
      await eventually(async () => sql("SELECT count(*) FROM pg_stat_activity WHERE usename = 'thistlewick'") === "0", 10_000, "the dead app's connections are gone");
      nobodys = queries() - before;
    } finally {
      containers.start("app");
    }
    const first = await firstRead(url(unread));
    console.log(`  first read after the restart: ${first.status} in ${first.took} ms, ${first.body.served?.from}`);
    expect(first.status).toBe(200);
    expect(first.took).toBeLessThan(3_000);
    const all = queries() - before;
    console.log(`  queries: ${nobodys} of the dead app, ${all - nobodys} for the first read`);
    expect(all - nobodys, "the first read costs one query").toBe(1);
    expect(nobodys, "while no app ran: at most the statement the killed app had sent").toBeLessThanOrEqual(1);
    await eventually(async () => (await copies(api, unread)).every((c) => c.holds === "page"), 5_000, "8 copies");
    await booksAgree(api, unread);
  });
});
