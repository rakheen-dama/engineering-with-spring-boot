// The independent QA: handing in, at the limits and beyond. Every answer is held against contracts/openapi/handing-in.yaml, and at the end every
// title against what was taken. On the running app, nobody else lending. Not a journey. With QA_ENV=k3d through the Gateway.
//   node exploratory/qa-handing-in.ts
import { createHash, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { connect } from "node:net";
import { setTimeout as sleep } from "node:timers/promises";
import { clusterSecrets, podLog } from "../support/cluster.ts";
import { K3D } from "../support/env.ts";
import { ask, D, H, HOST, MIN, NAMED, pass, say } from "./qa-books.ts";
import { audit, docker, ready, standing, until } from "./qa-parts.ts";

const env: Record<string, string> = K3D ? clusterSecrets() : Object.fromEntries(readFileSync(new URL("../../.env", import.meta.url), "utf8").split("\n").filter((l) => /^[A-Z_]+=/.test(l)).map((l) => [l.split("=")[0], l.slice(l.indexOf("=") + 1)]));
const run = `qh-${Date.now().toString(36)}`;
const wrong: string[] = [];
const expected = new Map<string, number>(); // what must be in ever, exactly
let titles = 0;
const title = () => `${run}-${(titles++).toString(36)}`;
const will = (t: string, n: number) => expected.set(t, (expected.get(t) ?? 0) + n);
const check = (ok: boolean, what: string, seen: unknown = "") => { say(`${ok ? "ok   " : "WRONG"} ${what}${seen === "" ? "" : `: ${seen}`}`); if (!ok) wrong.push(`${what}: ${seen}`); };
const text = (loans: [string, string | number][]) => JSON.stringify({ loans: loans.map(([titleId, at]) => ({ titleId, loanedAt: typeof at === "number" ? new Date(at).toISOString() : at })) });
const hand = (body: string, { key = randomUUID() as string, auth = `Bearer ${pass("qa-1")}`, more = {} as Record<string, string>, path = "/v1/loans", method = "POST" } = {}) =>
  ask(method, path, { body, headers: { ...(auth === "" ? {} : { Authorization: auth }), ...(key === "" ? {} : { "Idempotency-Key": key }), ...more } });
const told = (a: { status: number; body: any }) => `${a.status} ${a.body?.code ?? ""}`.trim();
/** Bytes as they are, and everything that comes back until the connection ends or `ms` are over. */
const raw = (bytes: (string | number)[], ms = 12_000, leave = -1) => new Promise<string>((ok) => {
  const c = connect(HOST.port, HOST.host); let all = "";
  const end = setTimeout(() => c.destroy(), ms);
  c.on("data", (d) => (all += d)).on("error", () => {}).on("close", () => { clearTimeout(end); ok(all); });
  void (async () => { for (const b of bytes) { if (typeof b === "number") await sleep(b); else if (!c.destroyed) c.write(b); } if (leave >= 0) { await sleep(leave); c.destroy(); } })();
});
const first = (answer: string) => (answer ? `${answer.split(" ")[1]} ${/"code":"([^"]+)"/.exec(answer)?.[1] ?? ""}`.trim() : "no answer");
const head = (length: number | null, more: string[] = [], { key = randomUUID() as string, line = "POST /v1/loans HTTP/1.1" } = {}) =>
  [line, `Host: ${NAMED}`, `Authorization: Bearer ${pass("qa-1")}`, "Content-Type: application/json", ...(key ? [`Idempotency-Key: ${key}`] : []), ...(length === null ? [] : [`Content-Length: ${length}`]), ...more, "", ""].join("\r\n");

await until(60_000, "ready", ready);
const marker = `LEAK${Date.now()}`; // never to be repeated back

say("── times at the limits");
const last: { title: string; at: number }[] = [];
const at = async (what: string, when: string | number, want: string, real = typeof when === "number" ? when : Date.parse(when)) => {
  const t = title(), a = await hand(text([[t, when]]));
  check(told(a) === want, what, told(a));
  if (a.status === 202) { will(t, 1); last.push({ title: t, at: real }); }
};
for (let i = 0; i < 2; i++) {
  await at("7 days less 0.5 s ago", Date.now() - 7 * D + 500, "202");
  await at("7 days and 1 ms ago", Date.now() - 7 * D - 1, "422 too-old");
  await at("60 s ahead (and the way)", Date.now() + 60_000, "202");
  await at("61 s ahead", Date.now() + 61_000, "422 clock-ahead");
}
const today = Math.floor(Date.now() / D) * D, month = Date.UTC(new Date().getUTCFullYear(), new Date().getUTCMonth(), 1), hour = Math.floor(Date.now() / H) * H;
for (const [what, edge] of [["month", month], ["day", today], ["yesterday's start", today - D], ["hour", hour], ["two hours ago", hour - 2 * H], ["minute", Math.floor(Date.now() / MIN) * MIN], ["the window's first minute", Math.floor(Date.now() / MIN) * MIN - 50 * MIN]] as [string, number][]) {
  if (edge < Date.now() - 7 * D) continue;
  await at(`the ${what}'s first ms`, edge, "202");
  await at(`and the one before`, edge - 1, "202");
  await at(`and 0.9999999 s before its end, cut and not rounded`, `${new Date(edge - 1000).toISOString().slice(0, 19)}.999999999Z`, "202", edge - 1);
}
await at("with an offset, a day's first moment", `${new Date(today + 14 * H).toISOString().slice(0, 19)}+14:00`, "202", today);
await at("without milliseconds", `${new Date(hour).toISOString().slice(0, 19)}Z`, "202", hour);
for (const bad of ["2026-02-30T10:00:00Z", "2027-01-01T24:00:00Z", "2027-01-01T10:00:60Z", "2027-01-01T10:00:00", "2027-01-01 10:00:00Z", "2027-01-01T10:00:00+25:00", "2027-01-01T10:00:00.Z", "", "now", "+002027-01-01T00:00:00Z", "２０２７-01-01T00:00:00Z", 'x"y'])
  await at(`a time such as ${JSON.stringify(bad)}`, bad, "400 invalid-request");
await at("the year 0", "0000-01-01T00:00:00Z", "422 too-old");
await at("the year 9999", "9999-12-31T23:59:59.999Z", "422 clock-ahead");

say("── sizes");
{
  const t = title(), now = Date.now();
  let a = await hand(text(Array.from({ length: 500 }, () => [t, now]))); check(told(a) === "202" && a.body.accepted === 500, "500 loans", told(a)); will(t, 500);
  a = await hand(text(Array.from({ length: 501 }, () => [title(), now]))); check(told(a) === "400 invalid-request", "501 loans", told(a));
  a = await hand('{"loans":[]}'); check(told(a) === "400 invalid-request", "none", told(a));
  const exact = text([[t, now]]), pad = (n: number) => exact.slice(0, -1) + " ".repeat(n - exact.length) + "}";
  a = await hand(pad(65_536)); check(told(a) === "202", "65,536 bytes", told(a)); if (a.status === 202) will(t, 1);
  a = await hand(pad(65_537)); check(told(a) === "413 body-too-large", "65,537 bytes", told(a));
  const long = `${run}-L`.padEnd(64, "x"), wide = Array.from({ length: 500 }, () => [long, now] as [string, number]);
  a = await hand(text(wide)); check(told(a) === "202", `500 loans with an id of 64 (${text(wide).length} bytes)`, told(a)); will(long, 500);
  a = await hand(text([[`${long}y`, now]])); check(told(a) === "400 invalid-request", "an id of 65", told(a));
}

say("── passes");
const good = pass("qa-1"), dot = good.indexOf(".");
const other = (c: string) => (c === "A" ? "B" : "A");
for (const [what, auth, want] of [
  ["none", "", "401 pass-invalid"], ["empty", "Bearer ", "401 pass-invalid"], ["Basic", `Basic ${good}`, "401 pass-invalid"], ["bearer in small letters", `bearer ${good}`, "202"], ["BEARER", `BEARER ${good}`, "202"],
  ["two spaces", `Bearer  ${good}`, "401 pass-invalid"], ["the last letter changed by its lowest bit", `Bearer ${good.slice(0, -1)}${String.fromCharCode(good.charCodeAt(good.length - 1) + 1).replace(/[^A-Za-z0-9_-]/, "0")}`, "401 pass-invalid"],
  ["the first letter of the signature", `Bearer ${good.slice(0, dot + 1)}${other(good[dot + 1])}${good.slice(dot + 2)}`, "401 pass-invalid"], ["with =", `Bearer ${good}=`, "401 pass-invalid"], ["another desk with this signature", `Bearer qa-2${good.slice(dot)}`, "401 pass-invalid"],
  ["the desk in capitals", `Bearer QA-1${good.slice(dot)}`, "401 pass-invalid"], ["no dot", `Bearer ${good.replace(".", "")}`, "401 pass-invalid"], ["cut short", `Bearer ${good.slice(0, -5)}`, "401 pass-invalid"], ["something behind it", `Bearer ${good} x`, "401 pass-invalid"],
  ["a desk of 33 letters", `Bearer ${pass("a".repeat(33))}`, "401 pass-invalid"], ["a desk of 32", `Bearer ${pass("a".repeat(32))}`, "202"], ["two in a list", `Bearer ${good}, Bearer ${good}`, "401 pass-invalid"], ["very long", `Bearer ${"a".repeat(5000)}`, "401 pass-invalid"], [marker, `Bearer ${marker}.${marker}`, "401 pass-invalid"],
] as [string, string, string][]) {
  const t = title(), a = await hand(text([[t, Date.now()]]), { auth });
  check(told(a) === want, `a pass: ${what}`, told(a));
  if (a.status === 202) will(t, 1); else if (a.text.includes(marker) || a.text.includes(good)) check(false, "the pass isn't repeated", a.text);
}

say("── keys and bodies");
const now = () => new Date().toISOString();
for (const [what, key, want] of [["none", "", "400 invalid-request"], ["64 characters", "k".repeat(64), "202"], ["65", "k".repeat(65), "400 invalid-request"], ["all signs", "A_z.:-9", "202"], ["a space inside", "a b", "400 invalid-request"], ["a slash", "a/b", "400 invalid-request"]] as [string, string, string][]) {
  const t = title(), a = await hand(text([[t, Date.now()]]), { key }); check(told(a) === want, `a key: ${what}`, told(a)); if (a.status === 202) will(t, 1);
}
for (const [what, body, want] of [
  ["no JSON", marker, "400"], ["empty", "", "400"], ["null", "null", "400"], ["a list", "[]", "400"], ["a number", "1", "400"], ["cut off", `{"loans":[{"titleId":"${title()}","loanedAt":"${now()}"}`, "400"], ["something behind it", `${text([[title(), Date.now()]])} x`, "400"], ["two objects", text([[title(), Date.now()]]).repeat(2), "400"],
  ["another field", `{"loans":[{"titleId":"${title()}","loanedAt":"${now()}"}],"${marker}":1}`, "400"], ["another field in a loan", `{"loans":[{"titleId":"${title()}","loanedAt":"${now()}","borrower":"${marker}"}]}`, "400"],
  ["the same field twice", `{"loans":[{"titleId":"${title()}","loanedAt":"${now()}"}],"loans":[{"titleId":"${title()}","loanedAt":"${now()}"}]}`, "400"],
  ["a number for a title", `{"loans":[{"titleId":5,"loanedAt":"${now()}"}]}`, "400"], ["a number for a time", `{"loans":[{"titleId":"${title()}","loanedAt":${Date.now()}}]}`, "400"], ["null for a loan", `{"loans":[null]}`, "400"], ["an object for loans", `{"loans":{}}`, "400"],
  ["an id with a slash", text([[`a/${run}`, Date.now()]]), "400"], ["an id with a sign first", text([[`-${run}`, Date.now()]]), "400"], ["an id with an umlaut", text([[`ä${run}`, Date.now()]]), "400"], ["an id with a zero byte", text([[`a\u0000${run}`, Date.now()]]), "400"], ["an id with a line's end", text([[`${run}\n`, Date.now()]]), "400"], ["deeply nested", `{"loans":${"[".repeat(5000)}${"]".repeat(5000)}}`, "400"],
  ["one bad among 9 good", text([...Array.from({ length: 9 }, () => [title(), Date.now()] as [string, number]), [title(), "never"]]), "400"],
] as [string, string, string][]) {
  const a = await hand(body); check(a.status === Number(want) && a.body?.code === "invalid-request", `a body: ${what}`, told(a)); if (a.text.replace(/"field":"[^"]*"/g, "").includes(marker)) check(false, `${what}: nothing but a field's name is repeated back`, a.text);
}
for (const [what, type, want] of [["text/plain", "text/plain", "415 unsupported-media-type"], ["a form", "application/x-www-form-urlencoded", "415 unsupported-media-type"], ["JSON with a charset", "application/json; charset=utf-8", "202"], ["JSON in UTF-16", "application/json; charset=utf-16", ""], ["nonsense", ";;;", "415 unsupported-media-type"]] as [string, string, string][]) {
  const t = title(), a = await hand(text([[t, Date.now()]]), { more: { "Content-Type": type } }); check(want ? told(a) === want : a.status < 500, `a body as ${what}`, told(a)); if (a.status === 202) will(t, 1);
}
for (const gz of ["gzip", "br"]) { const a = await hand(text([[title(), Date.now()]]), { more: { "Content-Encoding": gz } }); say(`      Content-Encoding ${gz}, and it isn't: ${told(a)}`); if (a.status === 202) { will(`${run}-${(titles - 1).toString(36)}`, 1); } if (a.status >= 500) check(false, `Content-Encoding ${gz}`, told(a)); }

say("── methods and paths");
for (const method of ["GET", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE", "PROPFIND"]) { const a = await hand(text([[title(), Date.now()]]), { method }); check([405, 501, 404].includes(a.status) || (method === "OPTIONS" && a.status < 405), `${method} /v1/loans`, told(a)); }
for (const path of ["/v1/loans/", "/v1//loans", "/v1/./loans", "/v1/x/../loans", "/v1/loans;a=b", "/v1/%6coans", "/V1/loans", "/v1/loans%2f", "/v1/loans%00", "//v1/loans", "/v1/loans/..", "/api/../v1/loans", "/v1\\loans"]) {
  // On k3d Envoy makes these plain before Dueslip sees them: then it is the right address, and the loan counts.
  const t = title(), a = await hand(text([[t, Date.now()]]), { path }), plain = K3D && ["/v1/./loans", "/v1/x/../loans", "/v1/%6coans", "/api/../v1/loans", "/v1\\loans"].includes(path);
  check(plain ? a.status === 202 : [400, 404, 405].includes(a.status), `POST ${path}`, told(a)); if (plain) will(t, 1);
}
{ const t = title(), a = await hand(text([[t, Date.now()]]), { path: `/v1/loans?x=${marker}` }); check(told(a) === "202", "a query is ignored", told(a)); if (a.status === 202) will(t, 1); }

say("── headers");
for (const [what, more] of [["our own caller token, true", { "X-Caller-Token": env.GATEWAY_TO_INGEST_TOKEN }], ["a wrong caller token", { "X-Caller-Token": marker }], ["a forged trace", { traceparent: "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01" }], ["a broken trace", { traceparent: marker, baggage: "a=b" }], ["X-Forwarded-*", { "X-Forwarded-For": "1.2.3.4", "X-Forwarded-Host": "evil", "X-Forwarded-Prefix": "/x" }], ["cookies", { Cookie: `a=${marker}` }], ["odd Accept", { Accept: "image/png" }], ["nonsense Accept", { Accept: ";;;" }], ["a method override", { "X-HTTP-Method-Override": "GET" }]] as [string, Record<string, string>][]) {
  const t = title(), a = await hand(text([[t, Date.now()]]), { more }); check(told(a) === "202", `with ${what}`, told(a)); if (a.status === 202) will(t, 1);
}
{ const a = await hand(text([[title(), Date.now()]]), { more: { "X-Big": "x".repeat(20_000) } }); check(a.status === 431, "a header of 20,000", told(a)); }
{
  const body = (t: string) => text([[t, Date.now()]]);
  const one = async (what: string, want: RegExp, bytes: (b: string) => (string | number)[], counts = true) => { const t = title(), b = body(t), a = first(await raw(bytes(b), 12_000)); check(want.test(a), what, a); if (a.startsWith("202") && counts) will(t, 1); };
  await one("two keys", /^400/, (b) => [head(b.length, ["Idempotency-Key: second", "Connection: close"]), b]);
  await one("two passes: the first is asked", /^(202|401|400)/, (b) => [head(b.length, [`Authorization: Bearer ${pass("qa-2")}`, "Connection: close"]), b]);
  await one("two lengths", /^400/, (b) => [head(b.length, [`Content-Length: ${b.length + 5}`, "Connection: close"]), b]);
  await one("a length and chunks", /^400/, (b) => [head(b.length, ["Transfer-Encoding: chunked", "Connection: close"]), `${b.length.toString(16)}\r\n${b}\r\n0\r\n\r\n`]);
  await one("chunks without a length", /^400 invalid-request/, (b) => [head(null, ["Transfer-Encoding: chunked", "Connection: close"]), `${b.length.toString(16)}\r\n${b}\r\n0\r\n\r\n`]);
  await one("a negative length", /^400/, (b) => [head(-5, ["Connection: close"]), b]);
  await one("Expect: 100-continue", /^(100|202)/, (b) => [head(b.length, ["Expect: 100-continue", "Connection: close"]), 300, b], false);
  will(`${run}-${(titles - 1).toString(36)}`, 1);
  await one("HTTP/1.0", /^(202|4)/, (b) => [head(b.length, [], { line: "POST /v1/loans HTTP/1.0" }), b]);
  await one("a whole address in the line", /^(202|4)/, (b) => [head(b.length, ["Connection: close"], { line: `POST http://${NAMED}/v1/loans HTTP/1.1` }), b]);
  // Two requests in one go on one connection: both count.
  const [t1, t2] = [title(), title()], [b1, b2] = [body(t1), body(t2)];
  const both = await raw([head(b1.length) + b1 + head(b2.length, ["Connection: close"]) + b2]);
  const n = both.split("HTTP/1.1 202").length - 1; check(n === 2, "two requests in one go", `${n} x 202`); will(t1, 1); will(t2, 1);
  // A body longer than it says: what is left over isn't a request.
  const t3 = title(), b3 = body(t3); const long = await raw([head(b3.length) + b3 + b3]); will(t3, 1);
  check(long.startsWith("HTTP/1.1 202") && !/HTTP\/1.1 5/.test(long), "a body longer than its length", long.match(/HTTP\/1.1 \d+/g));
}

say("── slow, and gone in the middle");
const maybe: [string, string, string][] = []; // title, key, body: sent, and nobody heard the answer
{
  const slow = async (what: string, pieces: (b: string) => (string | number)[]) => { const t = title(), b = text([[t, Date.now()]]), from = Date.now(), a = first(await raw(pieces(b), 40_000)); say(`      ${what}: ${a} after ${((Date.now() - from) / 1000).toFixed(1)} s`); if (a.startsWith("202")) will(t, 1); return [a, Date.now() - from] as const; };
  const r = await Promise.all([
    slow("a byte of the body every 300 ms", (b) => [head(b.length, ["Connection: close"]), ...[...b].flatMap((c) => [300, c])]),
    slow("half a body, then nothing", (b) => [head(b.length, ["Connection: close"]), b.slice(0, 40)]),
    slow("half a head, then nothing", () => [head(100).slice(0, 90)]),
    slow("a body in two halves, 2 s apart", (b) => [head(b.length, ["Connection: close"]), b.slice(0, 40), 2000, b.slice(40)]),
  ]);
  check(r[1][0].startsWith("408 not-recorded") && r[1][1] < 15_000, "half a body ends with 408 not-recorded", r[1].join(" after ms "));
  check(r[3][0] === "202", "two halves are taken", r[3][0]);
  // Gone right after the last byte, at different moments, 60 times; then the same again with the key: once.
  await Promise.all(Array.from({ length: 60 }, async (_, i) => { const t = title(), b = text([[t, Date.now()], [t, Date.now()]]), key = randomUUID(); await raw([head(b.length, [], { key }) + b], 5000, i); maybe.push([t, key, b]); }));
  // Gone in the middle of the body: nothing counts.
  await Promise.all(Array.from({ length: 30 }, async (_, i) => { const t = title(), b = text([[t, Date.now()]]); await raw([head(b.length) + b.slice(0, 50 + (i % 20))], 5000, 20); }));
  await sleep(3000);
  const again = await Promise.all(maybe.map(async ([t, key, b]) => { const a = await ask("POST", "/v1/loans", { body: b, headers: { Authorization: `Bearer ${pass("qa-1")}`, "Idempotency-Key": key } }); will(t, 2); return told(a); }));
  check(again.every((a) => a === "202"), "60 that went away before the answer, sent again", [...new Set(again)].join());
}

say("── the same key");
for (let i = 0; i < 5; i++) {
  const [t, key] = [title(), randomUUID() as string], b = text([[t, Date.now()], [`${t}-b`, Date.now()]]);
  const answers = await Promise.all(["qa-1", "qa-2", "qa-1", "qa-2", "qa-1", "qa-2"].map((d) => hand(b, { key, auth: `Bearer ${pass(d)}` })));
  check(answers.every((a) => a.status === 202), "one key, two desks, three times each at once", answers.map(told).join()); will(t, 2); will(`${t}-b`, 2);
  const u = title(), when = Date.now(), lists = [text([[u, when]]), text([[u, when], [u, when]]), text([[u, when + 1]])];
  const more = await Promise.all([...lists, ...lists].map((l) => hand(l, { key: `${key}x`.slice(0, 64) })));
  check(more.every((a) => a.status === 202), "one key with three lists, twice each at once", more.map(told).join()); will(u, 4);
}

say("── counted");
await until(40_000, "counted", async () => { const from = Date.now(); for (;;) { const b = await ask("GET", "/v1/board/ever?limit=1"); if (Date.parse(b.body.countedUpTo) > from) return true; await sleep(300); } });
await sleep(1000);
wrong.push(...(await audit({ prefix: run, counts: expected })));
const lists = { board: new Map<string, any>() };
for (const w of ["last-60-minutes", "today", "this-month", "ever"]) lists.board.set(w, (await ask("GET", `/v1/board/${w}?limit=1000`)).body);
const all = (await ask("GET", "/v1/sheets")).body.sheets as any[];
const sheets = new Map(await Promise.all(all.map(async (s) => [s, new Set((await ask("GET", `/v1/sheets/${s.kind}/${s.id}?limit=1000`)).body.titles.map((t: any) => t.titleId))] as const)));
let places = 0;
for (const l of last) {
  for (const [w, b] of lists.board) { const inside = (!b.start || l.at >= Date.parse(b.start)) && (!b.end || l.at < Date.parse(b.end)), listed = b.titles.some((t: any) => t.titleId === l.title); places++; if (listed !== inside && !(inside && b.titles.length >= 1000)) check(false, `${l.title} lent ${new Date(l.at).toISOString()} in ${w}`, listed); }
  for (const [s, ids] of sheets) { const inside = l.at >= Date.parse(s.start) && l.at < Date.parse(s.end); places++; if (ids.has(l.title) !== inside && !(inside && ids.size >= 1000)) check(false, `${l.title} lent ${new Date(l.at).toISOString()} on sheet ${s.id}`, ids.has(l.title)); }
}
say(`${last.length} loans at the edges looked for in ${places} places; ever exact for ${expected.size} titles`);

say("── nothing told");
const secrets = [...Object.entries(env).filter(([, v]) => String(v).length >= 20), ["pass qa-1", pass("qa-1").split(".")[1]], ["pass qa-2", pass("qa-2").split(".")[1]], ["what was sent in a wrong place (QA.md, m4)", marker]] as [string, string][];
for (const c of K3D ? ["gateway", "loan-ingest", "loan-counter", "top-titles", "desks", "kafka"] : (await standing()).keys()) {
  const { execFileSync } = await import("node:child_process");
  const log = K3D ? podLog(c, new Date(Date.now() - 24 * H)) : execFileSync("sh", ["-c", `docker logs ${c} 2>&1`], { maxBuffer: 1 << 28 }).toString();
  for (const [k, v] of secrets) if (log.includes(v)) check(false, `${k} is in ${c}'s log`, log.split("\n").find((l) => l.includes(v))!.slice(0, 300).replaceAll(v, "…"));
}
for (const s of ["gateway", "loan-ingest", "top-titles"]) {
  const t = await fetch(`${K3D ? "http://jaeger.localhost:38080" : "http://127.0.0.1:31130"}/api/v3/traces?${new URLSearchParams({ "query.service_name": s, "query.start_time_min": new Date(Date.now() - 20 * MIN).toISOString(), "query.start_time_max": new Date().toISOString(), "query.num_traces": "3000" })}`).then((r) => r.text());
  for (const [k, v] of secrets) if (t.includes(v)) check(false, `${k} is in ${s}'s traces`, t.slice(Math.max(0, t.indexOf(v) - 200), t.indexOf(v)));
  say(`      ${s}: ${t.length} characters of traces`);
}
void docker; void createHash;
for (const w of wrong) say(`WRONG ${w}`);
say(wrong.length ? `WRONG: ${wrong.length}` : "nothing wrong");
process.exit(wrong.length ? 1 : 0);
