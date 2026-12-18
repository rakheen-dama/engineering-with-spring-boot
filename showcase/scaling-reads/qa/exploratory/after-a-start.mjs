import { container, newProduct, until, ask } from "./lib.mjs";
import { call, ONE } from "./race.mjs";

// How long after a start does the app say "may take a few seconds" although Redis is well? One price after the other.
const product = await newProduct("start");
for (let i = 1; i <= 4; i++) {
  container("kill", "app"); container("start", "app");
  let first, said = [];
  for (;;) {
    const a = await call("PUT", `${ONE}/api/products/${product}/price`, { price: 5 });
    if (a.status !== 200) { if (first === undefined) { await new Promise((r) => setTimeout(r, 10)); continue; } said.push(a.status); continue; }
    first ??= performance.now();
    if (a.json.showsEverywhere) { const r = await call("GET", `${ONE}/api/products/${product}`);
      console.log(`${i}. ${said.filter((s) => s === "soft").length} changes "in a few seconds", the first "everywhere" ${Math.round(performance.now() - first)} ms after the first answer; first read after it: redisAway ${r.json?.served?.redisAway}`); break; }
    said.push("soft");
  }
  await until("up", async () => (await ask("GET", "/api/system/health")).json.services.cache === "UP");
}
process.exit();
