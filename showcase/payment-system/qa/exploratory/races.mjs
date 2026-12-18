// Every way to charge twice that needs no crash: parallel keys, one key in parallel, a key shared by two merchants, a
// token spent twice, cancel against charge, and an inquiry against a settlement run. The truth is the network's records.
import { Merchant, Staff, audit, check, docker, container, finish, settled, sleep, sql, tally, until } from "./lib.mjs";

const demo = new Merchant(), operator = await Staff.in("operator");
const onboarded = (await operator.call("POST", "/api/operator/merchants", { name: "QA Prints" })).json;
const second = new Merchant(onboarded.publishableKey, onboarded.secretKey);
const approvals = (payment) => sql("cardnetwork", `SELECT count(*) n FROM authorizations WHERE order_id = '${payment}' AND status = 'approved'`)[0].n;
const seen = (r) => r.status === 201 ? r.json.status : `${r.status} ${r.code}`;

for (const keyed of ["a key each", "the same key", "no key"]) {
  const payment = await demo.create(), tokens = await Promise.all(Array.from({ length: 20 }, () => demo.token()));
  const answers = await Promise.all(tokens.map((t, i) => demo.charge(payment, keyed === "the same key" ? tokens[0] : t, keyed === "a key each" ? `${payment}-${i}` : keyed === "no key" ? undefined : payment)));
  check(approvals(payment) === 1, `20 charges of one payment at once, ${keyed}`, `${approvals(payment)} approval; ${tally(answers.map(seen))}`);
  const ids = new Set(answers.filter((a) => a.status === 201).map((a) => a.json.id));
  check(ids.size === 1, "  every 201 names the same attempt", [...ids].length);
}
{
  const payments = await Promise.all(Array.from({ length: 10 }, () => demo.create())), token = await demo.token();
  const answers = await Promise.all(payments.map((p) => demo.charge(p, token)));
  const n = sql("cardnetwork", `SELECT count(*) n FROM authorizations WHERE order_id IN (${payments.map((p) => `'${p}'`)}) AND status = 'approved'`)[0].n;
  check(n === 1, "one token for ten payments at once", `${n} approval; ${tally(answers.map((a) => `${seen(a)} ${a.json?.declineCode ?? ""}`))}`);
}
{
  const key = `shared-${Date.now()}`, mine = await demo.create(700), theirs = await second.create(800);
  const [a, b] = await Promise.all([demo.charge(mine, await demo.token(), key), second.charge(theirs, await second.token(), key)]);
  check(a.json?.status === "succeeded" && b.json?.status === "succeeded" && a.json.id !== b.json.id, "two merchants use the same idempotency key", [seen(a), seen(b)]);
  const p = await second.create(900), stolen = await second.charge(p, await demo.token());
  check(stolen.json?.status === "failed" && approvals(p) === 0, "a merchant charges with another merchant's token", [seen(stolen), stolen.json?.declineCode]);
  const foreign = await second.charge(mine, await second.token(), key);
  check(foreign.status >= 400, "a merchant charges another merchant's payment", seen(foreign));
}
{
  const outcome = [];
  await Promise.all(Array.from({ length: 30 }, async () => {
    const payment = await demo.create(), token = await demo.token();
    const [charged, canceled] = await Promise.all([demo.charge(payment, token), sleep(Math.random() * 12).then(() => demo.call("POST", `/v1/payment-intents/${payment}/cancel`))]);
    const now = (await demo.get(payment)).json.status, n = approvals(payment);
    outcome.push(`${now}, charge ${seen(charged)}, cancel ${canceled.status}`);
    if ((now === "canceled") !== (n === 0) || (now === "succeeded") !== (n === 1)) check(false, "cancel against charge", `${payment} is ${now} with ${n} approvals`);
  }));
  check(true, "30 payments canceled and charged at once", tally(outcome));
}
{
  // 12 answers (or requests) are lost; the network is unreachable for the first questions; then the settlement file runs
  // as the next question falls due. Four are left out of the file, so the two disagree about them.
  const payments = [];
  for (const [kind, count] of [["lose_answer", 8], ["lose_request", 4]]) {
    await operator.call("POST", "/api/demo/network/faults", { kind, count });
    const made = await Promise.all(Array.from({ length: count }, async (_, i) => ({ id: await demo.create(1500 + i), token: await demo.token(), kind })));
    payments.push(...await Promise.all(made.map(async (p) => ({ ...p, answer: await demo.charge(p.id, p.token) }))));
  }
  check(payments.every((p) => p.answer.json?.status === "unknown"), "12 lost answers are unknown", tally(payments.map((p) => seen(p.answer))));
  const again = await Promise.all(payments.map(async (p) => demo.charge(p.id, await demo.token())));
  check(again.every((r) => r.status === 409), "charged again while unknown", tally(again.map(seen)));
  for (const p of payments.slice(0, 4)) {
    const ref = sql("cardnetwork", `SELECT reference FROM authorizations WHERE order_id = '${p.id}'`)[0].reference;
    await operator.call("PUT", `/api/demo/network/authorizations/${ref}/settlement`, { included: false, amount: null });
  }
  await docker("pause", container("card-network"));
  const ids = payments.map((p) => `'${p.id}'`).join(",");
  await until("every inquiry asked twice without an answer", 60, () => sql("reconciliation", `SELECT count(*) n FROM inquiries WHERE payment_intent_id IN (${ids}) AND attempts >= 2 AND leased_until IS NULL`)[0].n === 12, 200);
  await docker("unpause", container("card-network"));
  const wait = sql("reconciliation", `SELECT extract(epoch FROM min(next_at) - clock_timestamp()) * 1000 AS ms FROM inquiries WHERE payment_intent_id IN (${ids})`)[0].ms;
  await sleep(Math.max(0, wait));
  const runs = [];
  for (let i = 0; i < 12; i++) { runs.push((await operator.call("POST", "/api/operator/settlement-runs", {})).status); await sleep(120); }
  console.log(`     settlement runs started while the questions fell due: ${tally(runs)}`);
  await settled(90);
  const ended = sql("payments", `SELECT i.status, t.resolved_by FROM payment_intents i JOIN transactions t ON t.payment_intent_id = i.id WHERE i.id IN (${ids})`);
  check(payments.every((p) => approvals(p.id) <= 1), "inquiry against settlement: no payment has two approvals", tally(ended.map((e) => `${e.status} by ${e.resolved_by}`)));
  console.log(`     discrepancies about them: ${JSON.stringify(sql("reconciliation", `SELECT kind, ours_status, theirs_status, count(*) n FROM discrepancies WHERE payment_intent_id IN (${ids}) GROUP BY 1, 2, 3`))}`);
}
audit("after the races");
finish();
