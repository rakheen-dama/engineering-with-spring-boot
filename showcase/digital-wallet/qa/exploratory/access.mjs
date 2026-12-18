// node exploratory/access.mjs: another person's things by id, handle or movement; both roles' paths; forged identity headers;
// odd and encoded paths; the network's webhook with altered, replayed and old events; what the databases let each user do.
import { execFileSync } from "node:child_process";
import http1 from "node:http";
import { secret } from "../support/env.ts";
import { networkSignature } from "../support/signing.ts";
import { audit, check, container, finish, http, sql, tally, until } from "./lib.mjs";
import { Person, records, uid } from "./who.mjs";

const name = (r) => `${r.status}${r.code ? ` ${r.code}` : ""}`;
const raw = (method, path, headers = {}, body = undefined) => new Promise((resolve) => {
  const r = http1.request({ host: "localhost", port: 31100, method, path, headers, timeout: 15_000 }, (a) => { let s = ""; a.on("data", (d) => s += d); a.on("end", () => { let j = null; try { j = JSON.parse(s); } catch { /* */ } resolve({ status: a.statusCode, code: j?.code ?? null, text: s, json: j }); }); });
  r.on("error", (e) => resolve({ status: 0, code: e.code, text: "" })); r.on("timeout", () => r.destroy()); r.end(body);
});
const [ada, ben, eve] = await Promise.all([Person.open("Ada", 5000), Person.open("Ben", 0), Person.open("Eve", 0)]);
const paid = (await ada.pay(ben, 1234, uid(), { note: "for the boat" })).json.movement, out = (await ada.cashOut(1000)).json, top = ada.topUps()[0];
await ada.ended("cash-outs", out.id);
const steps = sql("wallet", `SELECT id FROM movements WHERE reference IN ('${out.id}', '${top.id}')`).map((m) => m.id);

console.log("\n== Eve looks for Ada's things");
const looks = [];
for (const path of [`/api/movements/${paid.id}`, ...steps.map((m) => `/api/movements/${m}`), `/api/cash-outs/${out.id}`, `/api/top-ups/${top.id}`]) looks.push(await eve.as("GET", path));
check(looks.every((r) => r.status === 404), "by id: not there", tally(looks.map(name)));
const benSees = [await ben.as("GET", `/api/movements/${paid.id}`), ...await Promise.all(steps.map((m) => ben.as("GET", `/api/movements/${m}`)))];
check(benSees[0].status === 200 && benSees.slice(1).every((r) => r.status === 404), "Ben sees the one between them, and nothing more", tally(benSees.map(name)));
const adas = await ada.as("GET", "/api/movements?limit=1"), cursor = adas.json.nextCursor;
const cursors = [await eve.as("GET", `/api/movements?cursor=${cursor}`), await eve.as("GET", `/api/cash-outs?cursor=${(await ada.as("GET", "/api/cash-outs?limit=1")).json.nextCursor ?? cursor}`)];
check(cursors.every((r) => r.status >= 400 || r.json.items.length === 0), "Ada's cursor shows Eve nothing", cursors.map(name).join(", "));
const person = await eve.as("GET", `/api/people/${ada.handle}`);
check(Object.keys(person.json).sort().join() === "handle,kind,name", "somebody's handle gives their name, no more", Object.keys(person.json).join());
const said = JSON.stringify([benSees[0].json, (await ben.as("GET", "/api/notifications")).json, (await ben.as("GET", "/api/movements")).json, (await ben.as("GET", "/api/wallet")).json]);
check(!said.includes(ada.userId) && !said.includes("acc_") && !/3766|2766/.test(said), "nor does Ben learn Ada's user id, account or balance");

console.log("\n== roles");
const person401 = [], asPerson = [], asOperator = [];
for (const [m, p] of [["GET", "/api/books/ledger"], ["POST", "/api/books/ledger"], ["GET", "/api/books/network"], ["POST", "/api/books/network"]]) asPerson.push(await eve.as(m, p));
for (const [m, p, body] of [["GET", "/api/wallet"], ["GET", "/api/movements"], ["GET", `/api/movements/${paid.id}`], ["GET", "/api/outbox"], ["GET", "/api/top-ups"], ["GET", "/api/cash-outs"], ["GET", "/api/notifications"], ["GET", "/api/payment-methods"], ["GET", `/api/people/${ada.handle}`], ["POST", "/api/transfers", { to: eve.handle, amount: 1 }], ["POST", "/api/cash-outs", { paymentMethodId: ada.bank, amount: 1 }]]) { asOperator.push(await http(m, p, { as: "operator", key: uid(), body })); person401.push(await http(m, p, { key: uid(), body })); }
check(asPerson.every((r) => r.code === "wrong-role"), "a person at the books", tally(asPerson.map(name)));
check(asOperator.every((r) => r.code === "wrong-role"), "the operator at a person's", tally(asOperator.map(name)));
check(person401.every((r) => r.code === "not-signed-in"), "nobody at either", tally(person401.map(name)));

console.log("\n== forged headers");
const forged = {
  "X-User-Id alone": await raw("GET", "/api/wallet", { "X-User-Id": ada.userId }), "Eve with Ada's X-User-Id": await raw("GET", "/api/wallet", { "X-Acting-As": eve.userId, "X-User-Id": ada.userId }),
  "Eve with X-User-Id operator at the books": await raw("GET", "/api/books/ledger", { "X-Acting-As": eve.userId, "X-User-Id": "operator" }), "two X-Acting-As": await raw("GET", "/api/wallet", { "X-Acting-As": [eve.userId, ada.userId] }),
  "x_acting_as": await raw("GET", "/api/wallet", { "X-Acting-As": eve.userId, "X_User_Id": ada.userId }), "Connection: X-User-Id": await raw("GET", "/api/wallet", { "X-Acting-As": eve.userId, Connection: "close, X-User-Id, X-Caller-Token" }),
  "a list": await raw("GET", "/api/wallet", { "X-Acting-As": `${eve.userId},${ada.userId}` }), "Operator": await raw("GET", "/api/books/ledger", { "X-Acting-As": "Operator" }), "sys:funding": await raw("GET", "/api/wallet", { "X-Acting-As": "sys:funding" }), "Ada's account id": await raw("GET", "/api/wallet", { "X-Acting-As": ada.row().id }),
};
for (const [what, r] of Object.entries(forged)) console.log(`  ${what}: ${name(r)} ${r.json?.handle === eve.handle ? "(Eve's own)" : r.json?.handle ?? ""}`);
check(Object.values(forged).every((r) => r.status >= 400 || r.json.handle === eve.handle), "nobody is taken for Ada or the operator");
const token = await raw("POST", "/internal/postings", { "X-Caller-Token": secret("FUNDING_TO_WALLET_TOKEN"), "Idempotency-Key": uid(), "Content-Type": "application/json" }, "{}");
check(token.status === 404 || token.status === 405, "/internal with a real caller token, from outside", name(token));

console.log("\n== odd paths");
const A = { "X-Acting-As": eve.userId }, odd = [];
for (const p of ["/api/../internal/totals", "/api/%2e%2e/internal/totals", "/api/wallet/../../internal/totals", "/api/wallet;x=1", "/api/wallet/", "/api//wallet", "//api/wallet", "/API/wallet", "/api/wallet%2f", "/api/%77allet", "/%61pi/wallet", "/api/books%2fledger", "/api/books/ledger/", "/api/movements/..%2f..%2finternal%2ftotals", "/api/people/..", "/api/people/%2e%2e%2finternal", "/api/docs/wallet-service/../x", "/internal/totals", "/internal/accounts/" + ada.userId, "/v1/charges", "/v1/payouts?limit=5", "/actuator", "/actuator/health", "/actuator/prometheus", "/v3/api-docs", "/api/v3/api-docs", "/api/demo/../wallet", "/api/demo/%2e%2e/wallet", "/api/demo/v1/charges", "/webhooks/payments/..", "/webhooks/%70ayments", "/api/wallet\\..\\x", "/api/docs/", "http://wallet-service:31101/internal/totals", "/WEB-INF/classes/gateway.yaml", "/gateway.yaml", "/application.yaml", "/api/movements/" + encodeURIComponent("mv_' OR 1=1--"), "/api/people/a%00b"]) for (const method of ["GET", "POST"]) odd.push({ p, method, r: await raw(method, p, { ...A, "Content-Type": "application/json" }) });
const open = odd.filter(({ r }) => r.status < 400 && !/<!doctype html/i.test(r.text)), broken = odd.filter(({ r }) => r.status >= 500 || r.status === 0);
console.log(`  ${tally(odd.map(({ r }) => `${name(r)}${/<!doctype html/i.test(r.text) ? " the page" : ""}`))}`);
check(!open.length, "none is answered with anything but the page or a refusal", open.map((o) => `${o.method} ${o.p}: ${name(o.r)} ${o.r.text.slice(0, 80)}`));
check(!broken.length, "none breaks anything", broken.map((o) => `${o.method} ${o.p}: ${name(o.r)}`));
check(!JSON.stringify(odd.map((o) => o.r.text)).includes("toppedUp"), "and none reaches the ledger's totals");

console.log("\n== the network's events, from somebody else");
const S = secret("NETWORK_WEBHOOK_SECRET"), now = Math.floor(Date.now() / 1000);
const event = (id, type, reference, amount = 1000, status = "paid") => JSON.stringify({ id, type, created: now, data: { object: { id: "po_" + "0".repeat(24), reference, amount, status } } });
const post = (body, signature) => raw("POST", "/webhooks/payments", { "Content-Type": "application/json", ...(signature && { "Network-Signature": signature }) }, body);
const had = ada.row().amount, id = "evt_" + uid().slice(0, 24), body = event(id, "payout.returned", out.id, 1000, "returned"), good = networkSignature(S, body);
const refused = { "none": await post(body), "of another body": await post(body.replace("1000", "9000"), good), "5 min 5 s old": await post(body, networkSignature(S, body, now - 305)), "from the future": await post(body, networkSignature(S, body, now + 320)), "an empty v1": await post(body, `t=${now},v1=`), "only t": await post(body, `t=${now}`), "two t": await post(body, `t=${now - 900},${good}`.replace(/,t=\d+/, "")), "upper case": await post(body, good.toUpperCase().replace("T=", "t=").replace("V1=", "v1=")), "another secret": await post(body, networkSignature("x", body)), "an empty secret": await post(body, networkSignature(" ", body)) };
check(Object.values(refused).every((r) => r.code === "signature-invalid"), "signatures that don't hold", Object.entries(refused).map(([w, r]) => `${w}: ${name(r)}`).join("; "));
// With a good signature, what it says isn't believed: the network is asked.
const lies = [await post(body, good), await post(body, good), await post(event("evt_" + uid().slice(0, 24), "payout.failed", out.id, 1000, "failed"), null ?? networkSignature(S, event("x", "y", "z")))];
const failed = event("evt_" + uid().slice(0, 24), "payout.failed", out.id, 1000, "failed"), twice = event("evt_" + uid().slice(0, 24), "charge.succeeded", top.id, 999_999, "succeeded"), nobody = event("evt_" + uid().slice(0, 24), "charge.succeeded", "tu_" + "0".repeat(24)), odds = event("evt_" + uid().slice(0, 24), "x", "mv_1'--");
const more = []; for (const b of [failed, twice, nobody, odds, "{}", "null", "[]", "{", '{"id":"a\\u0000","type":"t","data":{"object":{"reference":"tu_1"}}}']) more.push(await post(b, networkSignature(S, b)));
console.log(`  signed lies: ${lies.map(name).join(", ")}; ${more.map(name).join(", ")}`);
await until("the cash-out was asked about again", 10, async () => sql("funding", `SELECT next_check_at IS NULL AS rest FROM cash_outs WHERE id = '${out.id}'`)[0].rest);
check(ada.row().amount === had && (await ada.one("cash-outs", out.id)).status === "paid" && (await ada.one("top-ups", top.id)).status === "credited", "nothing moved", `${had}, then ${ada.row().amount}`);
check(more.every((r) => r.status < 500 && r.status), "none breaks anything");
const real = sql("outside", `SELECT body FROM events WHERE reference = '${top.id}'`)[0].body, again = await Promise.all(Array.from({ length: 20 }, () => post(real, networkSignature(S, real))));
check(again.every((r) => r.status === 204) && ada.row().amount === had, "the real event, 20 times at once", tally(again.map(name)));

console.log("\n== what each database user may do");
const as = (user, variable, database, query) => { try { return execFileSync("docker", ["exec", "-e", `PGPASSWORD=${secret(variable)}`, container("postgres"), "psql", "-h", "127.0.0.1", "-U", user, "-d", database, "-XqAt", "-c", query], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim() || "done"; } catch (e) { return `refused: ${String(e.stderr).split("\n")[0].slice(0, 110)}`; } };
const W = ["wallet", "WALLET_DB_PASSWORD", "wallet"];
const walls = { "change an entry": as(...W, "UPDATE entries SET amount = amount WHERE false"), "delete a movement": as(...W, "DELETE FROM movements WHERE false"), "grant itself the right": as(...W, "GRANT UPDATE ON entries TO wallet"), "switch triggers off": as(...W, "ALTER TABLE entries DISABLE TRIGGER ALL"), "truncate": as(...W, "TRUNCATE entries"),
  "below zero": as(...W, `UPDATE balances SET amount = -1 WHERE account_id = '${ben.row().id}'`), "a movement without entries": as(...W, `INSERT INTO movements (id, kind, from_account, to_account, owner_account, amount, key_owner, idempotency_key, request_hash) VALUES ('mv_x${uid()}', 'transfer', '${ada.row().id}', '${ben.row().id}', '${ben.row().id}', 5, 'x', '${uid()}', 'x')`),
  "funding in the wallet": as("funding", "FUNDING_DB_PASSWORD", "wallet", "SELECT 1"), "the network in funding": as("outside", "OUTSIDE_DB_PASSWORD", "funding", "SELECT 1"), "notification in the wallet": as("notification", "NOTIFICATION_DB_PASSWORD", "wallet", "SELECT 1") };
for (const [what, r] of Object.entries(walls)) console.log(`  ${what}: ${r}`);
// GRANT without the right to is a warning ("no privileges were granted"), so it is asked whether anything changed.
check(Object.entries(walls).every(([w, r]) => r.startsWith("refused") || w === "grant itself the right") && as(...W, "UPDATE entries SET amount = amount WHERE false").startsWith("refused"), "all refused");
const network = (() => { try { return execFileSync("docker", ["inspect", "-f", "{{range $n, $_ := .NetworkSettings.Networks}}{{$n}} {{end}}", container("outside-world")], { encoding: "utf8" }).trim(); } catch (e) { return String(e); } })();
check(network === "showcase-digital-wallet_outside", "the stand-in is on its own network only", network);
await records(out.id);
await audit("after the visitors");
finish();
