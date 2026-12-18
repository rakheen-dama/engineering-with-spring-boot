// node exploratory/mischief.mjs [part ...]: the network's faults, alone and together with services that are killed, frozen or
// stopped in the middle of a cash-out or top-up. Parts: faults, frozen, kills, returns, updown. All of them unless named.
import { audit, check, container, docker, finish, healthy, http, settled, sleep, sql, tally, until } from "./lib.mjs";
import { secret } from "../support/env.ts";
import { networkSignature } from "../support/signing.ts";
import { faults, insist, NONE, Person, records, uid } from "./who.mjs";

const parts = process.argv.slice(2), part = (name) => !parts.length || parts.includes(name);
const name = (r) => `${r.status}${r.code ? ` ${r.code}` : ""}`;
const kinds = (id) => sql("wallet", `SELECT kind FROM movements WHERE reference = '${id}' ORDER BY created_at, kind`).map((m) => m.kind.replace("cash_out_", "")).join(" > ");
const byKey = (p, key, table = "cash_outs") => sql("funding", `SELECT id, status, learned_by FROM ${table} WHERE user_id = '${p.userId}' AND idempotency_key = '${key}'`)[0];
const netted = async (p, balance, id, status, payouts, steps) => {
  const has = p.row().amount, there = (await records(id)), got = there.payouts.concat(there.charges);
  return check(has === balance && got.length === payouts && kinds(id) === steps, `ends as ${status}`, `balance ${has} (${balance}), ${got.map((x) => x.status)} at the network, ${kinds(id)}`);
};
const killAndStart = async (service, down = 0) => { await docker("kill", container(service)); await sleep(down); await docker("start", container(service)); };
await faults(NONE);

if (part("faults")) {
  console.log("\n== quiet, with the other faults under it");
  const ada = await Person.open("Ada", 10_000);
  await faults({ quiet: true, failNextPayout: true });
  const a = await ada.cashOut(1000);
  check(a.status === 202 && a.json.status === "unconfirmed" && ada.row().amount === 9000, "quiet and refused by the bank: on hold", `${name(a)} ${a.json?.status} after ${a.ms} ms`);
  const b = await ada.cashOut(1000), t = await ada.topUp(500);
  console.log(`  while quiet: a cash-out ${name(b)} ${b.json?.status} (${b.ms} ms), a top-up ${name(t)} ${t.json?.status} (${t.ms} ms)`);
  await faults({ quiet: false });
  const [a2, b2, t2] = await Promise.all([ada.ended("cash-outs", a.json.id), ada.ended("cash-outs", b.json.id), ada.ended("top-ups", t.json.id)]);
  check(a2.status === "given_back" && b2.status === "paid" && t2.status === "credited" && ada.row().amount === 9500, "then: given back, paid, credited", `${a2.status}, ${b2.status}, ${t2.status}; ${ada.row().amount}`);
  await http("POST", "/api/demo/network/lost-events/send");
  await sleep(2500);
  check(ada.row().amount === 9500, "the lost events change nothing", ada.row().amount);

  console.log("\n== 1.00 too much, with repeated and lost events, and quiet");
  const ben = await Person.open("Ben", 0);
  const over = [];
  for (const more of [{}, { repeatNextEvent: true }, { loseNextEvent: true }, { quiet: true }]) {
    await faults({ overchargeNextCard: true, ...more });
    const r = await insist(() => ben.topUp(1000));
    await until("the fault is used up", 15, async () => !(await faults({})).json.overchargeNextCard, 200);
    if (more.quiet) { await sleep(3000); await faults({ quiet: false }); }
    over.push((await ben.ended("top-ups", r.json.id)).status);
  }
  await http("POST", "/api/demo/network/lost-events/send");
  const fine = await ben.topUp(1000), end = await ben.ended("top-ups", fine.json.id);
  await sleep(2000);
  check(over.every((s) => s === "needs_person") && end.status === "credited" && ben.row().amount === 1000, "four wait for a person, the next one is credited", `${over}, ${end.status}; ${ben.row().amount}`);
}

if (part("returns")) {
  console.log("\n== the bank sends it back at the very moment it is paid");
  const ada = await Person.open("Ada", 10_000);
  const ids = [];
  for (let i = 0; i < 6; i++) {
    const c = (await ada.cashOut(100)).json;
    ids.push(c.id);
    const payout = (await records(c.id)).payouts[0];
    await until(`payout ${i + 1} can be sent back`, 30, async () => (await http("POST", `/api/demo/network/payouts/${payout.id}/send-back`)).status === 200, 5 + i * 10);
  }
  for (const id of ids) await until(`${id} returned`, 60, async () => (await ada.one("cash-outs", id)).status === "returned");
  check(ada.row().amount === 10_000 && ids.every((id) => kinds(id) === "hold > paid > returned"), "all six are back, through every step", `${ada.row().amount}; ${tally(ids.map(kinds))}`);

  console.log("\n== sent back while its event is lost (quiet), and while funding-service is away for 80 s");
  const [q, f] = [(await ada.cashOut(1100)).json, (await ada.cashOut(1200)).json];
  await ada.ended("cash-outs", q.id); await ada.ended("cash-outs", f.id);
  const back = async (id) => (await http("POST", `/api/demo/network/payouts/${(await records(id)).payouts[0].id}/send-back`)).status;
  await faults({ quiet: true }); await back(q.id); await sleep(1000); await faults({ quiet: false });
  await docker("stop", container("funding-service"));
  await back(f.id);
  console.log(`  funding-service stopped; the event: ${JSON.stringify((await records(f.id)).events.map((e) => `${e.type} ${e.state}`))}`);
  await until("the network gives that event up", 90, async () => (await records(f.id)).events.some((e) => e.type === "payout.returned" && e.state === "given_up"), 1000);
  await docker("start", container("funding-service"));
  await healthy();
  const now = async () => `${(await ada.one("cash-outs", q.id)).status}, ${(await ada.one("cash-outs", f.id)).status}; balance ${ada.row().amount}`;
  const both = async () => (await ada.one("cash-outs", q.id)).status === "returned" && (await ada.one("cash-outs", f.id)).status === "returned";
  // SETTLE_CHECK_MAX is a minute here: whatever still asks has asked by then.
  const { took } = await until("both were noticed without a person", 100, both, 1000);
  console.log(`  ${took ?? "100"} s after it was back: ${await now()}`);
  const books = (await http("POST", "/api/books/network", { as: "operator" })).json;
  console.log(`  Books: agrees ${books.agrees}, unexplained ${books.unexplained}: ${JSON.stringify(books.differences.filter((d) => d.why === "unexplained"))}`);
  const sent = await http("POST", "/api/demo/network/lost-events/send");
  if (took === null) await until("and after the lost events were sent", 10, both);
  console.log(`  after "Send lost events now" (${sent.json?.sent}): ${await now()}`);
  // Any event makes it ask once more, and that is all it takes. Sent here so that the books agree again for the next script.
  for (const id of [q.id, f.id]) {
    const body = JSON.stringify({ id: `evt_${uid().slice(0, 24)}`, type: "payout.returned", created: 1, data: { object: { id: "po_x", reference: id, amount: 1, status: "returned" } } });
    await fetch("http://localhost:31100/webhooks/payments", { method: "POST", headers: { "Content-Type": "application/json", "Network-Signature": networkSignature(secret("NETWORK_WEBHOOK_SECRET"), body) }, body });
  }
  await until("asked once more, both are returned", 15, both);
  console.log(`  after one more question each: ${await now()}`);
}

if (part("frozen")) {
  console.log("\n== a service that stops answering in the middle of a cash-out, and comes back");
  for (const [service, after, seconds] of [["wallet-service", 4, 12], ["wallet-service", 6, 30], ["outside-world", 10, 12], ["postgres", 6, 12], ["funding-service", 6, 12]]) {
    const ada = await Person.open("Ada", 5_000), key = uid();
    const going = ada.cashOut(2000, key);
    await sleep(after);
    await docker("pause", container(service));
    const back = sleep(seconds * 1000).then(() => docker("unpause", container(service)));
    const first = await going;
    const t = service === "outside-world" ? await ada.topUp(300) : null;
    await back; await healthy();
    const r = await insist(() => ada.cashOut(2000, key));
    const end = r.json?.id ? await ada.ended("cash-outs", r.json.id) : r.json;
    console.log(`  ${service} frozen after ${after} ms for ${seconds} s: first told ${name(first)} ${first.json?.status} after ${first.ms} ms; again ${name(r)}; in the end ${end?.status}`);
    if (t) await ada.ended("top-ups", t.json.id);
    await netted(ada, t ? 3300 : 3000, r.json.id, "paid", 1, "hold > paid");
    check(ada.cashOuts().length === 1, "one cash-out");
  }
  console.log("\n== wallet-service frozen for 30 s in the very middle of a hold (kept waiting for Ada's row until then)");
  {
    const ada = await Person.open("Ada", 5_000), key = uid();
    const row = docker("exec", container("postgres"), "psql", "-U", "postgres", "-d", "wallet", "-c", `BEGIN; SELECT 1 FROM balances WHERE account_id = '${ada.row().id}' FOR UPDATE; SELECT pg_sleep(1.2); COMMIT;`);
    await sleep(400);
    const going = ada.cashOut(2000, key);
    await sleep(300);
    await docker("pause", container("wallet-service"));
    const back = sleep(30_000).then(() => docker("unpause", container("wallet-service")));
    await row;
    const first = await going, again = await ada.cashOut(2000, key), other = await ada.cashOut(2000);
    console.log(`  first told ${name(first)} ${first.json?.status} after ${first.ms} ms; the same again ${name(again)} ${again.json?.status}; another one ${name(other)}`);
    await back; await healthy();
    check(first.status === 202 && first.json.status === "requested", "recorded, and it goes on by itself", first.json?.status);
    await ada.ended("cash-outs", first.json.id);
    await netted(ada, 3000, first.json.id, "paid", 1, "hold > paid");
    check(ada.cashOuts().length === 1, "one cash-out");
  }
  console.log("\n== the network's process stopped for 40 s");
  const ada = await Person.open("Ada", 5_000);
  await docker("stop", container("outside-world"));
  const c = await ada.cashOut(1000), t = await ada.topUp(600), l = await ada.as("POST", "/api/payment-methods", { body: { testToken: "test-card-declined" } }), b = await http("POST", "/api/books/network", { as: "operator" });
  console.log(`  cash-out ${name(c)} ${c.json?.status} (${c.ms} ms), top-up ${name(t)} ${t.json?.status} (${t.ms} ms), link ${name(l)}, compare ${name(b)}`);
  await sleep(40_000);
  await docker("start", container("outside-world")); await healthy();
  const ends = [await ada.ended("cash-outs", c.json.id), await ada.ended("top-ups", t.json.id)].map((x) => x.status);
  check(ends.join() === "paid,credited" && ada.row().amount === 4600, "both went through by themselves", `${ends}; ${ada.row().amount}`);
}

if (part("kills")) {
  console.log("\n== killed at a moment of its own, with ten cash-outs, six top-ups and ten payments under way");
  const services = ["funding-service", "wallet-service", "outside-world", "gateway"];
  for (let round = 0; round < 12; round++) {
    const service = services[round % 4], after = Math.round(Math.random() * 350);
    const ada = await Person.open("Ada", 10_000), ben = await Person.open("Ben", 0);
    if (round % 3 === 1) await faults({ failNextPayout: true });
    if (round % 3 === 2) await faults({ quiet: true });
    const work = [
      ...Array.from({ length: 10 }, () => { const k = uid(); return insist(() => ada.cashOut(500, k)); }),
      ...Array.from({ length: 6 }, () => { const k = uid(); return insist(() => ada.topUp(200, k)); }),
      ...Array.from({ length: 10 }, () => { const k = uid(); return insist(() => ada.pay(ben, 100, k)); })];
    await sleep(after);
    await killAndStart(service, 200);
    if (round % 3 === 2) { await sleep(4000); await faults({ quiet: false }); }
    const told = await Promise.all(work);
    await healthy();
    for (const c of told.slice(0, 16)) if (c.json?.id) c.end = (await ada.ended(c.json.id.startsWith("co_") ? "cash-outs" : "top-ups", c.json.id)).status;
    const outs = told.slice(0, 10), tops = told.slice(10, 16), pays = told.slice(16);
    const expected = 10_000 - 500 * outs.filter((o) => o.end === "paid").length + 200 * tops.filter((x) => x.end === "credited").length - 100 * pays.filter((p) => p.status < 300).length;
    const net = sql("outside", `SELECT count(*) n FROM payouts WHERE reference IN (${outs.map((o) => `'${o.json?.id}'`).join()}) AND status = 'paid'`)[0].n;
    check(ada.row().amount === expected && ben.row().amount === 1000 && ada.cashOuts().length === 10 && ada.topUps().length === 7 && net === outs.filter((o) => o.end === "paid").length,
      `${service} killed after ${after} ms${["", ", one payout to fail", ", quiet"][round % 3]}`, `${tally(told.map((x) => x.end ?? name(x)))}; balance ${ada.row().amount} (${expected}); tries ${Math.max(...told.map((x) => x.answers.length))} at most`);
    await faults(NONE);
  }
}

if (part("updown")) {
  console.log("\n== run.sh down and up in the middle of open cash-outs");
  const { execFileSync } = await import("node:child_process");
  const ada = await Person.open("Ada", 10_000), ben = await Person.open("Ben", 0);
  const keys = Array.from({ length: 12 }, uid);
  await faults({ quiet: true });
  const calls = keys.slice(0, 6).map((k) => ada.cashOut(300, k));
  await sleep(700);
  await faults({ quiet: false });
  calls.push(...keys.slice(6).map((k) => ada.cashOut(300, k)), ...Array.from({ length: 5 }, () => ada.topUp(400)));
  for (let i = 0; i < 20; i++) ada.pay(ben, 10);
  await sleep(60);
  const run = (...args) => execFileSync("../run.sh", args, { encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });
  run("down"); console.log(`  down; told meanwhile: ${tally((await Promise.all(calls)).map((r) => `${name(r)} ${r.json?.id ? r.json.status : ""}`))}`);
  run("up", "--no-build"); console.log("  up again");
  const again = await Promise.all(keys.map((k) => insist(() => ada.cashOut(300, k))));
  const ends = await Promise.all(again.map((r) => ada.ended("cash-outs", r.json.id)));
  check((await settled()).took !== null, "everything settled");
  const topped = ada.topUps().filter((t) => t.status === "credited" && t.amount === 400).length;
  check(ends.every((e) => e.status === "paid") && ada.cashOuts().length === 12 && ada.row().amount === 10_000 - 3600 + 400 * topped - ben.row().amount, "twelve cash-outs paid once each", `${tally(ends.map((e) => e.status))}; balance ${ada.row().amount}, ${topped} top-ups, Ben has ${ben.row().amount}`);
}
await settled();
await audit("after the mischief");
finish();
