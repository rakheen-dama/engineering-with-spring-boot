import { ask, cacheInUse, container, newProduct, pause, queries, redis, until } from "./lib.mjs";

// J7 step 3, taken apart: whose statement is each of the counted ones? Counts before the freeze, after the thaw while no
// app is running at all, and after the new process's first read.

for (let i = 1; i <= 3; i++) {
  await cacheInUse();
  const product = await newProduct("killed");
  const before = queries();
  container("pause", "postgres");
  try {
    const lost = ask("GET", `/api/products/${product}`).catch(() => null);
    await until("the rebuild has its turn", () => redis("EXISTS", `product:${product}:rebuild`) === "1", 5_000);
    container("kill", "app");
    await lost;
  } finally {
    container("unpause", "postgres");
  }
  await until("Postgres answers", () => queries() >= 0);
  await pause(500);                                    // it finishes what was in its sockets
  const nobody = queries();
  container("start", "app");
  const first = await until("the first answer", () => ask("GET", `/api/products/${product}`));
  const after = queries();
  const copies = (await ask("GET", `/api/products/${product}/copies`)).json.copies.map((c) => c.holds);
  console.log(`${i}. while no app ran: +${nobody - before}; the first read: +${after - nobody} (${first.status}, ${first.ms} ms, ${first.json.facts.map((f) => f.text).join(" | ")}); copies now: ${[...new Set(copies)]}`);
}
