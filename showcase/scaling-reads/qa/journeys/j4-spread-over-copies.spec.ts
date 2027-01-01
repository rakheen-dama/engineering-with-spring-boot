import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { booksAgree, letIn, monitor, newProduct, queries, read, tally } from "../support/thistlewick";

// ACCEPTANCE.md J4. A hot product is spread over its copies. Counted by Redis itself (MONITOR).

test("J4 a hot product is spread over its copies", async ({ page, request }) => {
  const api = new Api(request);
  const product = await newProduct(api, "J4");
  await read(api, product);
  const before = queries();

  const redis = monitor();
  await expect.poll(redis.seen).toContain("OK");
  let told;
  try {
    const run = await letIn(page, product, { readsPerSecond: 200, seconds: 10 });
    told = await tally(page, api, run);
  } finally {
    await redis.stop();
  }

  expect(told.told.cache).toBe(2_000);
  const keys = new Map<string, number>();
  for (const line of redis.seen().split("\n")) {
    // 1797600000.123456 [0 172.18.0.5:40112] "HMGET" "product:42:5" "v" "view1"
    const command = line.match(/^[\d.]+ \[\d+ (\S+)\] "(\w+)" "([^"]+)"/);
    if (command && command[1] !== "lua" && command[2].toUpperCase() === "HMGET") keys.set(command[3], (keys.get(command[3]) ?? 0) + 1);
  }
  console.log(`  HMGETs by key: ${JSON.stringify(Object.fromEntries([...keys].sort()))}`);
  const total = [...keys.values()].reduce((a, b) => a + b, 0);
  expect(total).toBeGreaterThanOrEqual(2_000);
  expect(total).toBeLessThanOrEqual(2_010);
  expect([...keys.keys()].sort()).toEqual([1, 2, 3, 4, 5, 6, 7, 8].map((copy) => `product:${product}:${copy}`));
  for (const reads of keys.values()) {
    expect(reads).toBeGreaterThanOrEqual(170);
    expect(reads).toBeLessThanOrEqual(330);
  }
  expect(queries() - before).toBe(0);
  await booksAgree(api, product);
});
