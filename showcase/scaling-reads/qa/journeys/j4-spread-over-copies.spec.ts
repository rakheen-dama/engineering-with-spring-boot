import { spawn } from "node:child_process";
import { once } from "node:events";
import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { booksAgree, letIn, newProduct, queries, read, tally } from "../support/thistlewick";

// ACCEPTANCE.md J4. A hot product is spread over its copies. Counted by Redis itself (MONITOR).

test("J4 a hot product is spread over its copies", async ({ page, request }) => {
  const api = new Api(request);
  const product = await newProduct(api, "J4");
  await read(api, product);
  const before = queries();

  // `docker exec` passes its own end on to redis-cli only through stdin, so the shell inside watches that.
  const monitor = spawn("docker", ["exec", "-i", "showcase-scaling-reads-redis-1", "sh", "-c", "redis-cli MONITOR & cat >/dev/null; kill $!"]);
  let seen = "";
  monitor.stdout.setEncoding("utf8").on("data", (text: string) => (seen += text));
  await expect.poll(() => seen).toContain("OK");
  let told;
  try {
    const run = await letIn(page, product, { readsPerSecond: 200, seconds: 10 });
    told = await tally(page, api, run);
  } finally {
    monitor.stdin.end();
    await once(monitor, "close");
  }

  expect(told.told.cache).toBe(2_000);
  const keys = new Map<string, number>();
  for (const line of seen.split("\n")) {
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
