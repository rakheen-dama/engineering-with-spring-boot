import { spawnSync } from "node:child_process";
import { cacheInUse, container, containers, K3D, pause, sql, until } from "./lib.mjs";
import { call, ONE } from "./race.mjs";

// A fresh app, one trouble with Redis, and when all is well again: do people still get the page they asked for?
//   node exploratory/after-a-freeze.mjs [trouble …]
const ids = sql("SELECT product_id FROM product_summaries WHERE product_id BETWEEN 100 AND 299").split("\n").map(Number);

/** `readers` and `writers` without a pause while `what` happens. */
async function under(readers, writers, what) {
  let stop = false, writes = 0;
  const people = [...Array(readers).keys()].map(async (i) => { for (let n = i * 13; !stop; n++) { await call("GET", `${ONE}/api/products/${ids[n % ids.length]}`); await pause(20); } })
    .concat([...Array(writers).keys()].map(async (i) => { for (let n = i * 17; !stop; n++) { await call("PUT", `${ONE}/api/products/${ids[n % ids.length]}/price`, { price: 9 }); writes++; } }));
  await pause(1_000); await what(); await pause(500); stop = true; await Promise.all(people);
  return writes;
}
const frozen = (s) => async () => { container("pause", "redis"); try { await pause(s * 1000); } finally { container("unpause", "redis"); } };
const troubles = {
  "nothing": () => 0,
  "Redis frozen 5 s, 20 readers": () => under(20, 0, frozen(5)),
  "Redis frozen 5 s, 20 readers, 5 writers": () => under(20, 5, frozen(5)),
  "Redis frozen 10 s, 60 writers": () => under(0, 60, frozen(10)),
  ...(K3D ? {} : { "Redis frozen 25 s, 60 writers": () => under(0, 60, frozen(25)) }),      // Kubernetes restarts what is frozen for so long
  "Redis killed for 5 s, 20 readers, 20 writers": () => under(20, 20, async () => { container("kill", "redis"); await pause(5_000); container("start", "redis"); }),
};
const asked = process.argv.slice(2);
for (const name of asked.length ? asked : Object.keys(troubles)) {
  containers.stop("app"); containers.start("app");
  await until("the app is up", async () => (await call("GET", `${ONE}/api/system/health`)).json?.services?.cache === "UP");
  const writes = await troubles[name]();
  await cacheInUse();
  const oom = [...containers.logs("app", 60).matchAll(/"type":"io.netty.util.internal.OutOfDirectMemoryError"/g)].length;
  const r = spawnSync("node", ["exploratory/cached-crowd.mjs", "8", "100,300"], { encoding: "utf8" });
  const finished = r.status === 0;                     // null: it was killed, or never ran
  const tried = !name.includes("writer") || writes > 0;
  if (!finished || !tried) process.exitCode = 1;
  console.log(`== ${name} (${writes} changes, ${oom} OutOfDirectMemoryError), then a crowd on cached pages\n${r.stdout.trim().split("\n").map((l) => `   ${l.slice(0, 420)}`).join("\n")}${r.stderr.slice(0, 300)}`);
  console.log(`${finished && tried ? "ok  " : "FAIL"} ${name}: the crowd's check ended with ${r.status ?? r.signal ?? r.error}${tried ? "" : ", but no change was made"}`);
}
process.exit();
