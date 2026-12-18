// payment-service, card-vault, card-network and the gateway die (SIGKILL) at different points of charges that take
// 0 to 400 ms at the network; then reconciliation-service dies between the network's answer and the settling.
import { Merchant, Staff, audit, check, container, docker, finish, healthy, settled, sleep, sql, tally, until } from "./lib.mjs";

const merchant = new Merchant(), operator = await Staff.in("operator");
const approvals = (payment) => sql("cardnetwork", `SELECT count(*) n FROM authorizations WHERE order_id = '${payment}' AND status = 'approved'`)[0].n;

async function customer(payment, token, key) {
  const until = Date.now() + 200_000;
  const answers = [];
  for (;;) {
    const r = await merchant.charge(payment, token, key);
    answers.push(r.status === 201 ? r.json.status : `${r.status} ${r.code}`);
    if (r.status === 201 && !["unknown", "pending"].includes(r.json.status)) return answers;
    if (Date.now() > until) return [...answers, "gave up"];
    await sleep(700);
  }
}

for (const victim of process.argv[2]?.split(",") ?? ["payment-service", "card-vault", "card-network", "gateway"]) {
  const made = [];
  for (let i = 0; i < 24; i++) made.push({ id: await merchant.create(2000 + i, `kill ${victim}`), token: await merchant.token() });
  for (const delayMs of [100, 200, 300, 400]) await operator.call("POST", "/api/demo/network/faults", { kind: "slow_answer", delayMs, count: 4 });
  const runs = made.map((p, i) => sleep(i * 20).then(() => customer(p.id, p.token, `k-${p.id}`)));
  await sleep(330);
  const before = sql("payments", `SELECT status, count(*) n FROM transactions WHERE payment_intent_id IN (${made.map((p) => `'${p.id}'`)}) GROUP BY 1`);
  await docker("kill", container(victim));
  await sleep(1500);
  await docker("start", container(victim));
  await healthy();
  const answers = await Promise.all(runs);
  console.log(`\n${victim} killed; attempts just before: ${JSON.stringify(before)}\n     first answers: ${tally(answers.map((a) => a[0]))}\n     last answers: ${tally(answers.map((a) => a.at(-1)))}`);
  const paid = made.map((p) => approvals(p.id));
  // One whose request never reached the network ends failed: nothing was charged, and the customer may try again.
  check(paid.every((n, i) => n === (answers[i].at(-1) === "succeeded" ? 1 : 0)), `${victim}: one approval where the last answer is succeeded, none where it is failed`, tally(paid.map((n, i) => `${answers[i].at(-1)} with ${n}`)));
  await operator.call("DELETE", "/api/demo/network/faults");
}

if (!process.argv[2] || process.argv[2].includes("reconciliation")) {
  // payment-service is paused, so the verdict can't be given; reconciliation-service dies holding the network's answer.
  const payments = [];
  for (const [kind, count] of [["lose_answer", 3], ["lose_request", 3]]) {
    await operator.call("POST", "/api/demo/network/faults", { kind, count });
    const made = await Promise.all(Array.from({ length: count }, async () => ({ kind, id: await merchant.create(3000, "kill reconciliation"), token: await merchant.token() })));
    await Promise.all(made.map((p) => merchant.charge(p.id, p.token)));
    payments.push(...made);
  }
  const ids = payments.map((p) => `'${p.id}'`).join(",");
  await until("no inquiry answered yet", 5, () => sql("reconciliation", `SELECT count(*) n FROM inquiries WHERE payment_intent_id IN (${ids})`)[0].n >= 3, 100);
  await docker("pause", container("payment-service"));
  const held = await until("an inquiry is at work", 60, () => sql("reconciliation", `SELECT count(*) n FROM inquiries WHERE payment_intent_id IN (${ids}) AND state = 'open' AND leased_until > now()`)[0].n > 0, 50);
  await sleep(300);
  await docker("kill", container("reconciliation-service"));
  await docker("unpause", container("payment-service"));
  console.log(`\nreconciliation-service killed with ${JSON.stringify(sql("reconciliation", `SELECT state, attempts, leased_until > now() AS leased, count(*) n FROM inquiries WHERE payment_intent_id IN (${ids}) GROUP BY 1, 2, 3`))}`);
  await docker("start", container("reconciliation-service"));
  const { took } = await until("all six are settled", 120, () => sql("payments", `SELECT count(*) n FROM transactions WHERE payment_intent_id IN (${ids}) AND status IN ('pending', 'unknown')`)[0].n === 0);
  for (const kind of ["lose_answer", "lose_request"]) {
    const mine = payments.filter((p) => p.kind === kind);
    const now = await Promise.all(mine.map(async (p) => `${(await merchant.get(p.id)).json.status}, ${approvals(p.id)} approvals`));
    check(now.every((n) => n === (kind === "lose_answer" ? "succeeded, 1 approvals" : "requires_payment_method, 0 approvals")), `${kind}: settled ${took} s after the kill`, tally(now));
  }
}
await settled();
audit("after the kills");
finish();
