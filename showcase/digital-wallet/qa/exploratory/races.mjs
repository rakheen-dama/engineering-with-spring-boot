// node exploratory/races.mjs: one balance spent by every mix at once (transfers and cash-outs, while being paid), a shop that
// spends while everybody pays it, and a crowd paying each other in every direction. The truth is the tables'.
import { audit, check, finish, settled, sql, tally } from "./lib.mjs";
import { deadlocks, insist, Person, uid } from "./who.mjs";

const name = (r) => `${r.status}${r.code ? ` ${r.code}` : ""}`;
const before = deadlocks();

for (let round = 1; round <= 5; round++) {
  console.log(`\n== ${round}: 100.00 spent 40 times at once, 10.00 each, while 20 × 1.00 comes in`);
  const [ada, ben] = [await Person.open("Ada", 10_000), await Person.open("Ben", 2_000)];
  const shop = await Person.open("Shop", 0, "shop");
  const outs = [], ins = [];
  for (let i = 0; i < 40; i++) {
    outs.push(i % 3 === 0 ? ada.cashOut(1000) : ada.pay(i % 3 === 1 ? ben : shop, 1000));
    if (i % 2) ins.push(ben.pay(ada, 100));
  }
  const [spent, paid] = [await Promise.all(outs), await Promise.all(ins)];
  console.log(`  spending: ${tally(spent.map(name))}; coming in: ${tally(paid.map(name))}`);
  const went = spent.filter((r) => r.status < 300 && r.status).length, came = paid.filter((r) => r.status === 201).length;
  const row = ada.row();
  check(row.amount === 10_000 + came * 100 - went * 1000 && row.least >= 0, "what Ada has is what she was told", `${row.amount} = 10000 + ${came} × 100 - ${went} × 1000`);
  check(went >= 10 && went <= 12, "she spent what she had, no more", went);
  check([...spent, ...paid].every((r) => [201, 202, 422, 503].includes(r.status)), "every answer was honest");
}

console.log("\n== a shop that sends its money away, and cashes out, while ten people pay it");
{
  const shop = await Person.open("Café", 0, "shop"), supplier = await Person.open("Supplier", 0), payers = await Promise.all(Array.from({ length: 10 }, (_, i) => Person.open(`P${i}`, 2_000)));
  let paying = true;
  const spends = [];
  const spender = async (cash) => { while (paying) { const has = (await shop.wallet())?.balance ?? 0; if (has) spends.push({ amount: has, cash, r: await (cash ? shop.cashOut(has) : shop.pay(supplier, has)) }); } };
  const spenders = [spender(false), spender(false), spender(true)];
  const told = (await Promise.all(payers.map(async (p) => { const mine = []; for (let i = 0; i < 60; i++) { const key = uid(); mine.push(await insist(() => p.pay(shop, 17, key))); } return mine; }))).flat();
  paying = false;
  await Promise.all(spenders);
  const ok = spends.filter((s) => s.r.status && s.r.status < 300), received = told.filter((r) => r.status < 300).length * 17;
  console.log(`  paid in: ${tally(told.map(name))}; spending: ${tally(spends.map((s) => `${s.cash ? "cash-out" : "transfer"} ${name(s.r)}`))}`);
  const row = shop.row(), away = ok.reduce((t, s) => t + s.amount, 0);
  check(row.amount === received - away && row.least >= 0, "the shop's parts", `${row.amount} = ${received} - ${away}; smallest part ${row.least}`);
  check(supplier.row().amount === ok.filter((s) => !s.cash).reduce((t, s) => t + s.amount, 0), "the supplier has what was sent");
  const all = (await shop.wallet()).balance;
  if (all) { const r = await shop.pay(supplier, all + 1), s = await shop.pay(supplier, all); check(r.status === 422 && s.status === 201 && shop.row().amount === 0, "a cent more than everything is refused, everything goes", `${name(r)}, ${name(s)}`); }
}

console.log("\n== twelve people and two shops paying each other in every direction, with top-ups and cash-outs: 900 requests, 60 at once");
{
  const all = [...await Promise.all(Array.from({ length: 12 }, (_, i) => Person.open(`N${i}`, 3_000))), await Person.open("S1", 0, "shop"), await Person.open("S2", 0, "shop")];
  const told = [];
  let left = 900;
  const any = (list) => list[Math.floor(Math.random() * list.length)];
  await Promise.all(Array.from({ length: 60 }, async () => {
    while (left-- > 0) {
      const from = any(all), what = Math.random(), amount = 1 + Math.floor(Math.random() * 900), key = uid();
      const to = any(all.filter((p) => p !== from));
      const r = await insist(() => what < 0.85 ? from.pay(to, amount, key) : what < 0.95 ? from.cashOut(amount, key) : from.topUp(amount + 100, key));
      told.push({ from, to: what < 0.85 ? to : null, kind: what < 0.85 ? "transfer" : what < 0.95 ? "cash-out" : "top-up", amount, r });
    }
  }));
  console.log(`  ${tally(told.map((t) => `${t.kind} ${name(t.r)}`))}; tries beyond the first: ${told.reduce((t, x) => t + x.r.answers.length - 1, 0)}`);
  check((await settled()).took !== null, "everything settled");
  let off = 0;
  for (const p of all) {
    const spent = told.filter((t) => t.from === p && t.r.status < 300 && t.kind !== "top-up").reduce((t, x) => t + x.amount, 0);
    const got = told.filter((t) => t.to === p && t.r.status < 300).reduce((t, x) => t + x.amount, 0);
    const topped = p.topUps().filter((t) => t.status === "credited").reduce((t, x) => t + x.amount, 0);
    const row = p.row();
    if (row.amount !== topped + got - spent || row.least < 0) { off++; console.log(`  ${p.handle}: ${row.amount} and not ${topped} + ${got} - ${spent}`); }
  }
  check(off === 0, "each has exactly what they were told", `${all.length} people`);
  check(sql("funding", "SELECT count(*) n FROM cash_outs WHERE status NOT IN ('paid','refused','given_back','returned')")[0].n === 0, "no cash-out left open");
}
check(deadlocks() === before, "no deadlocks", `${before} before, ${deadlocks()} after`);
await audit("after the races");
finish();
