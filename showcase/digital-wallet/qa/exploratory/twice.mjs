// node exploratory/twice.mjs [rounds]: funding-service asks the wallet for a step twice (8 s each, one key). When the wallet stalls
// for longer than the first try, both are there when it goes on, and it works on them at the same moment. Are they one
// step, as the key promises? wallet-service is frozen for 12 s while holds, outcomes and credits are on their way.
import { audit, check, container, docker, finish, healthy, settled, sleep, sql, tally } from "./lib.mjs";
import { Person } from "./who.mjs";

const rounds = Number(process.argv[2] ?? 3), since = sql("funding", "SELECT now() AS at")[0].at;
const wrong = [];
for (let round = 0; round < rounds; round++) {
  for (const [what, after] of [["holds", 8 + 6 * round], ["outcomes and credits", 2150 + 60 * round]]) {
    const people = await Promise.all(Array.from({ length: 12 }, (_, i) => Person.open(`T${i}`, 5_000)));
    const asked = people.map((p, i) => i % 3 === 2 && what !== "holds" ? p.topUp(2000) : p.cashOut(2000));
    await sleep(after);
    await docker("pause", container("wallet-service"));
    await sleep(12_000);
    await docker("unpause", container("wallet-service"));
    const told = await Promise.all(asked);
    await healthy();
    const ends = await Promise.all(told.map(async (r, i) => r.json?.id ? (await people[i].ended(r.json.id.startsWith("co_") ? "cash-outs" : "top-ups", r.json.id)).status : `${r.status} ${r.code}`));
    console.log(`  ${what}, frozen after ${after} ms: ${tally(ends)}`);
    for (const [i, end] of ends.entries()) if (end === "needs_person") {
      const id = told[i].json.id, steps = sql("wallet", `SELECT kind FROM movements WHERE reference = '${id}' ORDER BY created_at`).map((m) => m.kind), payouts = sql("outside", `SELECT status FROM payouts WHERE reference = '${id}'`).map((p) => p.status);
      wrong.push(id);
      console.log(`    ${id}: the ledger has ${steps.join(" > ")}; the network ${payouts.join() || "no payout"}; they have ${people[i].row().amount}, on hold ${(await people[i].wallet()).onHold}; told: ${told[i].json.status}`);
    }
  }
}
check(wrong.length === 0, "no step was refused because its own twin had made it", `${wrong.length} wait for a person for ever, though nothing was wrong`);
const twins = (await docker("logs", "--since", new Date(since).toISOString(), container("funding-service"))).split("\n").filter((l) => l.includes("movement-recorded")).length;
console.log(`  funding-service: "the wallet won't … (movement-recorded)" ${twins} times`);
await settled();
await audit("after the twins");
finish();
