// node exploratory/rush.mjs [how often]: the lunch rush on a new shop. Payments per second, what it costs in memory, how far
// the outbox falls behind, and how long after the last answer it is empty and everybody has been told.
import { audit, check, finish, http, outboxWaiting, settled, sleep, sql, tally, watchMemory } from "./lib.mjs";

const memory = watchMemory();
for (let round = 1; round <= Number(process.argv[2] ?? 1); round++) {
  const shop = (await http("POST", "/api/people", { body: { handle: `rush-${Date.now()}`, name: "Chloe's Café", kind: "shop" } })).json;
  const started = await http("POST", "/api/demo/crowd/runs", { body: { kind: "lunch_rush", shop: shop.handle } });
  if (started.status !== 202) throw new Error(`${started.status} ${started.code}`);
  let run = started.json, behind = 0;
  while (!["done", "failed"].includes(run.state)) {
    if (run.state !== "preparing") behind = Math.max(behind, outboxWaiting());
    await sleep(1000);
    run = (await http("GET", `/api/demo/crowd/runs/${run.id}`)).json ?? run;
  }
  const ended = Date.parse(run.endedAt), paying = (ended - Date.parse(run.firstPaymentAt)) / 1000;
  const left = outboxWaiting();
  await settled(300);
  const [last] = sql("notification", "SELECT extract(epoch FROM max(stored_at)) * 1000 AS at FROM notifications");
  const [sent] = sql("wallet", "SELECT extract(epoch FROM max(sent_at)) * 1000 AS at FROM outbox");
  console.log(`rush ${round}: ${run.told.paid} paid in ${paying.toFixed(1)} s = ${(run.told.paid / paying).toFixed(0)} a second; ${JSON.stringify(run.told)}`);
  console.log(`  outbox: ${behind} waiting at most, ${left} when the rush was over; empty ${((sent.at - ended) / 1000).toFixed(1)} s and everybody told ${((last.at - ended) / 1000).toFixed(1)} s after its end`);
  check(run.state === "done" && run.told.paid === run.told.payments && run.ledger.agrees, "every payment was made once", tally([run.state, `${run.ledger?.received} received`]));
}
await memory();
await audit("after the rush");
finish();
