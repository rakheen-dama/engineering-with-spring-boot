// node exploratory/keys.mjs: idempotency keys across people, kinds and bodies, after refusals and lost answers; and odd requests.
import http1 from "node:http";
import { BASE_URL } from "../support/env.ts";
import { audit, check, finish, http, settled, sql, tally } from "./lib.mjs";
import { insist, Person, uid } from "./who.mjs";

const name = (r) => `${r.status}${r.code ? ` ${r.code}` : ""}`;
const movements = (p) => sql("wallet", `SELECT count(*) n FROM movements m JOIN accounts a ON a.id = m.from_account WHERE a.user_id = '${p.userId}' AND m.kind = 'transfer'`)[0].n;
const [ada, ben, cy] = await Promise.all([Person.open("Ada", 20_000), Person.open("Ben", 5_000), Person.open("Cy", 0)]);

console.log("\n== one key for everything");
const k = uid();
const first = [await ada.pay(ben, 100, k), await ben.pay(ada, 100, k), await ada.topUp(300, k), await ada.cashOut(200, k), await ben.cashOut(200, k), await ben.topUp(300, k)];
check(first.map((r) => r.status).join() === "201,201,202,202,202,202", "two people, three kinds: six requests of their own", first.map(name).join(", "));
const changed = [await ada.pay(ben, 101, k), await ada.pay(cy, 100, k), await ada.pay(ben, 100, k, { note: "n" }), await ada.topUp(301, k), await ada.cashOut(201, k)];
check(changed.every((r) => r.code === "idempotency-key-reused"), "with a changed amount, payee or note: refused", changed.map(name).join(", "));
const second = [await ada.pay(ben, 100, k), await ada.pay(ben, 100, k, { note: "" }), await ada.topUp(300, k), await ada.cashOut(200, k)];
check(second.every((r) => r.status === 200) && second[0].json.movement.id === first[0].json.movement.id && second[2].json.id === first[2].json.id && second[3].json.id === first[3].json.id, "again as it was: the first one's answer", second.map(name).join(", "));
const others = await ada.as("POST", "/api/top-ups", { key: uid(), body: { paymentMethodId: ben.card, amount: 500 } }), bank = await ada.as("POST", "/api/cash-outs", { key: uid(), body: { paymentMethodId: ben.bank, amount: 500 } }), wrongKind = await ada.as("POST", "/api/cash-outs", { key: uid(), body: { paymentMethodId: ada.card, amount: 500 } });
check([others, bank, wrongKind].every((r) => r.code === "payment-method-unusable"), "Ben's card, Ben's bank, a card to cash out to", [others, bank, wrongKind].map(name).join(", "));

console.log("\n== the service's own keys, used by a person");
const t = (await ada.topUp(700)).json, c = (await ada.cashOut(700)).json;
const theirs = await Promise.all(["top-up", "cash-out-hold", "cash-out-paid", "cash-out-given-back", "cash-out-returned"].flatMap((s) => [ada.pay(cy, 1, `${s}:${t.id}`), ada.pay(cy, 1, `${s}:${c.id}`)]));
check(theirs.every((r) => r.status === 201), "ten transfers", tally(theirs.map(name)));
check((await ada.ended("top-ups", t.id)).status === "credited" && (await ada.ended("cash-outs", c.id)).status === "paid", "and neither the top-up nor the cash-out minded");

console.log("\n== after a refusal");
const key = uid(), no = await cy.pay(ben, 5000, key), noCash = await cy.cashOut(5000, key);
await ada.pay(cy, 6000);
const yes = await cy.pay(ben, 5000, key), yes2 = await cy.pay(ben, 5000, key), still = await cy.cashOut(5000, key), other = await cy.cashOut(500, key);
check(no.status === 422 && yes.status === 201 && yes2.status === 200 && movements(cy) === 1, "a refused transfer's key is free, and then pays once", [no, yes, yes2].map(name).join(", "));
check(noCash.status === 422 && still.code === "insufficient-funds" && other.code === "idempotency-key-reused", "a refused cash-out's key stays refused", [noCash, still, other].map(name).join(", "));

console.log("\n== copies at once, and answers nobody waits for");
for (const [what, send] of [["transfer", (x) => ada.pay(ben, 10, x)], ["top-up", (x) => ada.topUp(200, x)], ["cash-out", (x) => ada.cashOut(10, x)]]) {
  const x = uid(), copies = await Promise.all(Array.from({ length: 20 }, () => send(x)));
  const ids = new Set(copies.map((r) => r.json?.movement?.id ?? r.json?.id)), firsts = copies.filter((r) => r.status === 201 || r.status === 202).length;
  check(ids.size === 1 && firsts === 1 && copies.every((r) => r.status < 300), `20 copies of one ${what}`, `${tally(copies.map(name))}, ${ids.size} id`);
}
{
  const had = movements(ada);
  const ends = await Promise.all(Array.from({ length: 60 }, async (_, i) => {
    const x = uid(), lost = await ada.as("POST", "/api/transfers", { key: x, body: { to: ben.handle, amount: 3 }, timeout: 1 + i % 30 });
    return { lost: name(lost), r: await insist(() => ada.pay(ben, 3, x)) };
  }));
  console.log(`  hung up after 1 to 30 ms: ${tally(ends.map((e) => e.lost))}; then ${tally(ends.map((e) => name(e.r)))}`);
  check(movements(ada) - had === 60, "60 payments, each made once", movements(ada) - had);
  const outs = await Promise.all(Array.from({ length: 10 }, async (_, i) => { const x = uid(); await ada.as("POST", "/api/cash-outs", { key: x, body: { paymentMethodId: ada.bank, amount: 5 }, timeout: 5 + i * 8 }); return insist(() => ada.cashOut(5, x)); }));
  check(new Set(outs.map((r) => r.json?.id)).size === 10 && ada.cashOuts().filter((o) => o.amount === 5).length === 10, "10 cash-outs the same way", tally(outs.map(name)));
}

console.log("\n== requests that aren't as they should be");
const had = [ada.row().amount, sql("wallet", "SELECT count(*) n FROM movements")[0].n, sql("funding", "SELECT (SELECT count(*) FROM top_ups) + (SELECT count(*) FROM cash_outs) n")[0].n];
const raw = (path, { key: idem = [uid()], body, as = [ada.userId] }) => new Promise((resolve) => {
  const r = http1.request(BASE_URL + path, { method: "POST", headers: { "Content-Type": "application/json", "X-Acting-As": as, ...(idem && { "Idempotency-Key": idem }) } }, (a) => { let s = ""; a.on("data", (d) => s += d); a.on("end", () => { let j = null; try { j = JSON.parse(s); } catch { /* */ } resolve({ status: a.statusCode, code: j?.code ?? null, text: s }); }); });
  r.on("error", (e) => resolve({ status: 0, code: e.code, text: "" })); r.end(body);
});
const to = ben.handle, odd = {};
for (const amount of ["0", "-1", "1000001", "1.5", "1.0", "1e2", '"100"', "null", "true", "[]", "99999999999999999999", "NaN", "0100"]) odd[`amount ${amount}`] = await raw("/api/transfers", { body: `{"to":"${to}","amount":${amount}}` });
for (const amount of ["99", "-1", "0.5", "1000001", "9223372036854775808"]) { odd[`top-up ${amount}`] = await raw("/api/top-ups", { body: `{"paymentMethodId":"${ada.card}","amount":${amount}}` }); if (amount !== "99") odd[`cash-out ${amount}`] = await raw("/api/cash-outs", { body: `{"paymentMethodId":"${ada.bank}","amount":${amount}}` }); }
Object.assign(odd, {
  "no key": await raw("/api/transfers", { key: null, body: `{"to":"${to}","amount":1}` }), "an empty key": await raw("/api/transfers", { key: [""], body: `{"to":"${to}","amount":1}` }),
  "a key of 256": await raw("/api/transfers", { key: ["k".repeat(256)], body: `{"to":"${to}","amount":1}` }), "a key with a blank": await raw("/api/cash-outs", { key: ["a b"], body: `{"paymentMethodId":"${ada.bank}","amount":1}` }),
  "two keys": await raw("/api/transfers", { key: ["a1" + uid(), "b1" + uid()], body: `{"to":"${to}","amount":1}` }), "two keys, cash-out": await raw("/api/cash-outs", { key: ["a1" + uid(), "b1" + uid()], body: `{"paymentMethodId":"${ada.bank}","amount":1}` }),
  "a field too many": await raw("/api/transfers", { body: `{"to":"${to}","amount":1,"from":"${ben.handle}"}` }), "amount twice": await raw("/api/transfers", { body: `{"to":"${to}","amount":1,"amount":2}` }),
  "note with NUL": await raw("/api/transfers", { body: `{"to":"${to}","amount":1,"note":"a\\u0000b"}` }), "note of 81": await raw("/api/transfers", { body: `{"to":"${to}","amount":1,"note":"${"x".repeat(81)}"}` }),
  "half a surrogate": await raw("/api/transfers", { body: `{"to":"${to}","amount":1,"note":"\\ud800"}` }),
  "to myself": await raw("/api/transfers", { body: `{"to":"${ada.handle}","amount":1}` }), "to sys:on-hold": await raw("/api/transfers", { body: `{"to":"sys:on-hold","amount":1}` }), "to nobody": await raw("/api/transfers", { body: `{"to":"nobody-at-all","amount":1}` }),
  "a method with NUL": await raw("/api/cash-outs", { body: `{"paymentMethodId":"a\\u0000b","amount":1}` }), "half a body": await raw("/api/transfers", { body: `{"to":"${to}","amo` }), "no body": await raw("/api/transfers", { body: "" }), "an array": await raw("/api/transfers", { body: "[]" }), "null": await raw("/api/transfers", { body: "null" }),
});
// Taken, and worth knowing: of two amounts in one body the last counts.
const taken = ["amount twice"].map((what) => { const r = odd[what]; delete odd[what]; return `${what}: ${name(r)}`; });
console.log(`  taken: ${taken.join(", ")}`);
for (const [what, r] of Object.entries(odd)) console.log(`  ${what}: ${name(r)}`);
check(Object.values(odd).every((r) => r.status >= 400 && r.status < 500 && r.code), "each is a refusal with a code", Object.entries(odd).filter(([, r]) => !(r.status >= 400 && r.status < 500 && r.code)).map(([w, r]) => `${w}: ${name(r)}`));
const has = [ada.row().amount, sql("wallet", "SELECT count(*) n FROM movements")[0].n, sql("funding", "SELECT (SELECT count(*) FROM top_ups) + (SELECT count(*) FROM cash_outs) n")[0].n];
// Earlier top-ups and cash-outs may still settle meanwhile, so only new requests and transfers count.
check(has[2] === had[2] && movements(ada) === sql("wallet", `SELECT count(*) n FROM movements WHERE key_owner = '${ada.userId}'`)[0].n, "and nothing was recorded but that one", `${had} then ${has}`);
for (const q of ["limit=0", "limit=101", "limit=x", "cursor=x", "cursor=AAAA", "cursor=%00", "cursor=" + "A".repeat(300)]) for (const p of ["movements", "cash-outs", "notifications"]) { const r = await ada.as("GET", `/api/${p}?${q}`); if (r.status >= 500 || r.status === 0) check(false, `${p}?${q.slice(0, 20)}`, name(r)); }
const stranger = await http("POST", "/api/transfers", { as: "usr_" + "0".repeat(24), key: uid(), body: { to, amount: 1 } });
check(stranger.code === "person-unknown", "a user id nobody has", name(stranger));
await settled();
await audit("after the keys");
finish();
