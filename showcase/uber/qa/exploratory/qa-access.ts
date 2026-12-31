// Independent QA: somebody seeing or changing what isn't theirs. Every route as nobody, as a stranger of either kind, as the dispatcher and as
// somebody unknown; odd headers, ids, methods, bodies and paths, sent byte for byte. Not a journey.   node exploratory/qa-access.ts
import { connect } from "node:net";
import { readFileSync } from "node:fs";
import { newSession, Person, send, type Answer } from "../support/api.ts";
import { area, away, destinationOf } from "../support/geo.ts";
import { rideRow, sql } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { within } from "../support/wait.ts";
import { APP, attempt, check, main } from "./lib.ts";
import { audit, handedOver } from "./qa-audit.ts";

const PORT = 31100;
/** A request exactly as written: no tidying of the address, headers as given (repeats allowed). */
function raw(method: string, path: string, headers: [string, string][] = [], body = "", type = "application/json"): Promise<{ status: number; text: string }> {
  return new Promise((resolve, reject) => {
    const s = connect(PORT, "127.0.0.1");
    const own = headers.some(([k]) => /^(content-length|transfer-encoding)$/i.test(k));
    const head = [`${method} ${path} HTTP/1.1`, `Host: localhost:${PORT}`, "Connection: close", ...headers.map(([k, v]) => `${k}: ${v}`), ...(body ? [`Content-Type: ${type}`, ...(own ? [] : [`Content-Length: ${Buffer.byteLength(body)}`])] : [])].join("\r\n");
    const parts: Buffer[] = [];
    s.setTimeout(10_000, () => s.destroy(new Error("timeout")));
    s.on("data", (d) => parts.push(d)).on("close", () => {
      const text = Buffer.concat(parts).toString();
      resolve({ status: Number(text.split(" ")[1] ?? 0), text });
    }).on("error", (e) => (parts.length ? undefined : reject(e)));
    s.write(`${head}\r\n\r\n${body}`);
  });
}
const code = (a: Answer) => `${a.status}${a.body?.code ? ` ${a.body.code}` : ""}`;
const bodyOf = (text: string) => text.slice(text.indexOf("\r\n\r\n") + 4);
const secrets = readFileSync(`${APP}/.env`, "utf8").split("\n").filter((l) => /TOKEN|PASSWORD/.test(l) && !l.startsWith("#")).map((l) => l.split("=")[1]).filter((v) => v?.length > 8);
/** Nothing of the inside, and nothing that was sent, comes back. */
const INSIDE = /ride-service:|location-service:|city:31|postgres|jdbc|org\.springframework|java\.|Exception|\bat com\.|SELECT |redis:\/\/|kafka:/i;
const all: { what: string; status: number; text: string }[] = [];
const seen = (what: string, status: number, text: string) => all.push({ what, status, text });

await main("J1", async (scene) => {
  const { ada, ben, cas, gwen } = scene;
  const here = area("J1");
  const [dee, eli, finn, nobody, unknown] = [new Person("dee"), new Person("eli"), new Person("finn"), new Person(""), new Person("mallory")];
  await scene.phone("dee", away(here, 200), "ACCEPT");
  const adas = await requests(ada, here);
  check((await settled(ada, adas.id, adas.at + 60_000)).status === "MATCHED", "Ada has a ride with Dee");
  await scene.phone("eli", away(here, 300), "nothing");
  const bens = await requests(ben, here);
  const offer = (await within(30, "Eli has Ben's offer", async () => (await scene.offers(bens.id))[0])).id;
  const [adasRow, bensRow] = [await rideRow(adas.id), await rideRow(bens.id)];
  const casFare = await cas.fare(here, destinationOf(here));
  const adaFare = (await sql("SELECT fare_id FROM rides WHERE id = :'r'::uuid", { r: adas.id }))[0][0];
  const call = (who: Person, method: string, path: string, body?: unknown, headers: Record<string, string> = {}) => send({ as: who.id || undefined, method, path, body, headers });

  // ── Somebody else's ride and offer, as everybody who isn't in it ──
  const ways: [string, string, unknown?][] = [["GET", `/api/rides/${adas.id}`], ["GET", `/api/rides/${adas.id}/car`], ["POST", `/api/rides/${adas.id}/cancel`, { while: "MATCHED" }], ["POST", `/api/rides/${adas.id}/pickup`], ["POST", `/api/rides/${adas.id}/complete`]];
  for (const [method, path, body] of ways) {
    for (const [who, expected] of [[ben, "404 not-found"], [cas, "404 not-found"], [finn, "404 not-found"], [eli, "404 not-found"], [gwen, "404 not-found"], [nobody, "401 not-signed-in"], [unknown, "401 person-unknown"]] as const) {
      const a = await call(who, method, path, body);
      const step = /pickup|complete/.test(path);
      const ok = code(a) === expected || (step && [ben, cas, gwen].includes(who as never) && code(a) === "403 drivers-only");
      if (!ok) check(false, `${who.id || "nobody"}: ${method} ${path.replace(adas.id, "<ada's>")} is ${expected}`, `${code(a)} trace ${a.trace}`);
      seen(`${who.id} ${method} ${path}`, a.status, JSON.stringify(a.body));
    }
  }
  check(code(await call(ada, "POST", `/api/rides/${adas.id}/pickup`)).startsWith("40"), "Ada can't pick herself up", code(await call(ada, "POST", `/api/rides/${adas.id}/pickup`)));
  check(code(await call(ada, "POST", `/api/rides/${adas.id}/complete`)).startsWith("40"), "nor finish her ride", code(await call(ada, "POST", `/api/rides/${adas.id}/complete`)));
  for (const who of [dee, finn, ada, gwen, unknown, nobody]) for (const answer of ["ACCEPT", "DECLINE"]) {
    const a = await call(who, "PUT", `/api/driver/offers/${offer}`, { answer });
    if (![401, 403, 404].includes(a.status)) check(false, `${who.id} can't ${answer} Eli's offer`, `${code(a)} trace ${a.trace}`);
  }
  for (const who of [ben, gwen]) {
    const a = await call(who, "POST", "/api/rides", { fareId: casFare });
    check(a.status === 404, `${who.id} can't buy Cas' price`, code(a));
  }
  check((await call(ben, "POST", "/api/rides", { fareId: adaFare })).status === 404, "nor the ride that Ada's price bought");
  check(adasRow === await rideRow(adas.id) && bensRow === await rideRow(bens.id), "neither row has changed");

  // ── The other kind of person, nobody, somebody unknown, on every other route ──
  const at = `lat=${here.lat}&lng=${here.lng}`;
  const place = { pickup: { lat: here.lat, lng: here.lng }, destination: destinationOf(here) };
  const table: [string, string, unknown, Record<string, string>][] = [
    ["POST", "/api/fares", place, { "": "401", dee: "403 riders-only", mallory: "401 person-unknown" }],
    ["POST", "/api/rides", { fareId: casFare }, { "": "401", dee: "403 riders-only", mallory: "401 person-unknown" }],
    ["GET", "/api/rides", undefined, { "": "401", dee: "200", mallory: "401 person-unknown" }],
    ["GET", "/api/rides/current", undefined, { "": "401", dee: "403 riders-only", mallory: "401 person-unknown" }],
    ["GET", "/api/driver", undefined, { "": "401", ada: "403 drivers-only", gwen: "403 drivers-only", mallory: "401 person-unknown" }],
    ["POST", "/api/driver/back", undefined, { "": "401", ada: "403 drivers-only", mallory: "401 person-unknown" }],
    ["GET", "/api/dispatch/rides", undefined, { "": "401", ada: "403 dispatchers-only", dee: "403 dispatchers-only", mallory: "403 dispatchers-only" }],
    ["GET", `/api/dispatch/drivers?${at}`, undefined, { "": "401", ada: "403 dispatchers-only", dee: "403 dispatchers-only" }],
    ["GET", "/api/city", undefined, { "": "401", ada: "403 dispatchers-only", dee: "403 dispatchers-only" }],
    ["POST", "/api/city/drivers", { count: 1, around: { lat: here.lat, lng: here.lng }, radiusMetres: 100, silentPercent: 0 }, { "": "401", ada: "403 dispatchers-only" }],
    ["DELETE", "/api/city/drivers", undefined, { "": "401", ada: "403 dispatchers-only" }],
    ["POST", "/api/city/concert", { riders: 1, at: { lat: here.lat, lng: here.lng } }, { "": "401", dee: "403 dispatchers-only" }],
    ["PUT", "/api/city/partners/maps", { answering: false }, { "": "401", ada: "403 dispatchers-only" }],
    ["PUT", "/api/city/partners/push", { answering: false }, { "": "401", dee: "403 dispatchers-only" }],
    ["GET", "/api/driver/push", undefined, { "": "401" }],
    ["POST", "/api/driver/position", { session: newSession(), seq: 1, lat: here.lat, lng: here.lng }, { "": "401" }],
    ["GET", "/api/me", undefined, { "": "401", mallory: "401 person-unknown" }],
    ["PUT", "/api/me", { name: "Nobody" }, { "": "401" }],
  ];
  for (const [method, path, body, who] of table) for (const [id, expected] of Object.entries(who)) {
    const a = await call(new Person(id), method, path, body);
    if (!code(a).startsWith(expected)) check(false, `${id || "nobody"}: ${method} ${path.split("?")[0]} is ${expected}`, `${code(a)} trace ${a.trace}`);
    seen(`${id} ${method} ${path}`, a.status, JSON.stringify(a.body));
  }
  const { partners } = await gwen.city();
  check(partners.maps && partners.push, "the partners are as they were");
  console.log(`      ${ways.length * 7 + table.reduce((n, t) => n + Object.keys(t[3]).length, 0) + 12} calls by the wrong people`);

  // ── Who is calling: odd headers ──
  const mine = `/api/rides/${adas.id}`;
  const heads: [string, [string, string][]][] = [
    ["X-Acting-As twice, Ada first", [["X-Acting-As", "ada"], ["X-Acting-As", "ben"]]], ["twice, Ada last", [["X-Acting-As", "ben"], ["X-Acting-As", "ada"]]],
    ["a list", [["X-Acting-As", "ben,ada"]]], ["capitals", [["X-Acting-As", "ADA"]]], ["a space inside", [["X-Acting-As", "a da"]]], ["empty", [["X-Acting-As", ""]]], ["%61da", [["X-Acting-As", "%61da"]]],
    ["a forged X-User-Id", [["X-Acting-As", "ben"], ["X-User-Id", "ada"]]], ["only X-User-Id", [["X-User-Id", "ada"]]], ["x_user_id", [["X-Acting-As", "ben"], ["x_user_id", "ada"]]], ["X-User-Id by Connection", [["X-Acting-As", "ben"], ["Connection", "X-User-Id"], ["X-User-Id", "ada"]]],
    ...secrets.slice(0, 40).map((s): [string, [string, string][]] => ["a real token, and a forged X-User-Id", [["X-Acting-As", "ben"], ["X-Caller-Token", s], ["X-User-Id", "ada"]]]),
    ["X-Original-URL", [["X-Acting-As", "ben"], ["X-Original-URL", "/internal/rides"], ["X-Rewrite-URL", "/internal"]]], ["X-Forwarded-*", [["X-Acting-As", "ben"], ["X-Forwarded-Prefix", "/internal"], ["X-Forwarded-Host", "evil"], ["Forwarded", "for=1;host=evil"]]],
  ];
  for (const [what, headers] of heads) {
    const { status, text } = await raw("GET", mine, headers);
    if (![400, 401, 404].includes(status) || text.includes("KRB")) check(false, `${what}: Ada's ride stays hers`, text.slice(0, 200));
    seen(what, status, text);
  }
  check((await raw("POST", `${mine}/cancel`, [["X-Acting-As", "ben"], ["X-HTTP-Method-Override", "GET"], ["X-User-Id", "ada"]], '{"while":"MATCHED"}')).status === 404, "a forged cancellation is 404");
  check((await raw("GET", "/api/dispatch/rides", [["X-Acting-As", "ada"], ["X-User-Id", "gwen"], ["X-Dispatcher", "true"]])).status === 403, "Ada isn't the dispatcher by any header");

  // ── Paths byte for byte ──
  const id = adas.id;
  const paths = [`/api/rides/${id}/`, `/api//rides/${id}`, `//api/rides/${id}`, `/api/rides/../rides/${id}`, `/api/x/../rides/${id}`, `/api/rides/%2e%2e/dispatch/rides`, `/api/rides/..;/dispatch/rides`, `/api/rides;x=1/${id}`, `/api/rides/${id};x`, `/api/rides/${id}%2Fcar`, `/api/rides/${id}%2fcancel`, `/api/%72ides/${id}`, `/api/rides/${id}%00`, `/api/rides/${id}%0d%0aX:1`,
    `/api\\rides\\${id}`, `/api/rides/${id.toUpperCase()}`, `/api/rides/${id.replaceAll("-", "")}`, `/api/rides/{${id}}`, `/API/rides/${id}`, `http://localhost:31100/api/rides/${id}`, `/internal/drivers/taken`, `/api/internal/drivers/taken`, `/api/../internal/drivers/taken`, `/api/rides/../../internal/rides/${id}/give-up`, "/maps/route", "/push", "/actuator", "/actuator/env", "/actuator/health", "/api/actuator/env", "/v3/api-docs", "/api/v3/api-docs", "/api/docs/kafka",
    "/api/docs/matching-service", "/api/docs/..%2f..%2factuator", "/api/%64ispatch/rides", "/api/dispatch%2Frides", "/api/driver/offers/", `/api/driver/offers/${offer}`, "/api/rides/1", "/api/rides/null", "/api/rides/%", "/api/rides/%zz", `/${"a".repeat(9000)}`, `/api/rides/${"9".repeat(3000)}`, "/.env", "/BOOT-INF/classes/gateway.yaml", "/static/../gateway.yaml", "/assets/../../gateway.yaml", "/assets/%2e%2e/gateway.yaml"];
  for (const method of ["GET", "POST"]) for (const path of paths) {
    const r = await raw(method, path, [["X-Acting-As", "ben"]], method === "POST" ? "{}" : "").catch((e) => ({ status: -1, text: String(e.message) }));
    const page = r.text.includes("<!doctype html>") || r.text.includes("<!DOCTYPE html>");
    if (!(page && r.status === 200 && !path.startsWith("/api")) && !(r.status >= 400 && r.status < 500)) check(false, `${method} ${path.slice(0, 80)}: 4xx, or the page`, `${r.status} ${bodyOf(r.text).slice(0, 160)}`);
    seen(`${method} ${path.slice(0, 80)}`, r.status, page ? "" : r.text);
  }
  for (const [method, path] of [["DELETE", mine], ["PATCH", mine], ["PUT", mine], ["TRACE", mine], ["OPTIONS", mine], ["CONNECT", mine], ["HEAD", mine], ["FOO", mine], ["DELETE", "/api/rides"], ["GET", `/api/driver/offers/${offer}`], ["DELETE", "/api/me"], ["PUT", "/api/fares"]]) {
    const r = await raw(method, path, [["X-Acting-As", "ben"]]).catch((e) => ({ status: -1, text: String(e.message) }));
    if (!(r.status >= 400 && r.status < 502 && r.status !== 500)) check(false, `${method} ${path.replace(id, "<ada's>")} is refused`, `${r.status} ${bodyOf(r.text).slice(0, 160)}`);
    seen(`${method} ${path}`, r.status, r.text);
  }

  // ── Bodies ──
  const as = (who: string): [string, string][] => [["X-Acting-As", who]];
  const big = `{"fareId":"${"x".repeat(200_000)}"}`;
  const deep = "[".repeat(20_000) + "]".repeat(20_000);
  const bodies: [string, string, string, string, string?][] = [
    ["cas", "POST", "/api/rides", "", ], ["cas", "POST", "/api/rides", "{"], ["cas", "POST", "/api/rides", "null"], ["cas", "POST", "/api/rides", "[]"], ["cas", "POST", "/api/rides", '{"fareId":null}'], ["cas", "POST", "/api/rides", '{"fareId":"x"}'], ["cas", "POST", "/api/rides", '{"fareId":7}'], ["cas", "POST", "/api/rides", `{"fareId":"${casFare}","riderId":"ada"}`], ["cas", "POST", "/api/rides", `{"fareId":"${casFare}","cents":1}`], ["cas", "POST", "/api/rides", big], ["cas", "POST", "/api/rides", deep], ["cas", "POST", "/api/rides", `fareId=${casFare}`, "application/x-www-form-urlencoded"], ["cas", "POST", "/api/rides", `{"fareId":"${casFare}"}`, "text/plain"],
    ...['{"pickup":{"lat":91,"lng":0},"destination":{"lat":0,"lng":0}}', '{"pickup":{"lat":"NaN","lng":0},"destination":{"lat":0,"lng":0}}', '{"pickup":{"lat":NaN,"lng":0},"destination":{"lat":0,"lng":0}}', '{"pickup":{"lat":1e400,"lng":0},"destination":{"lat":0,"lng":0}}', '{"pickup":{"lat":0},"destination":{"lat":0,"lng":0}}', '{"pickup":{"lat":0,"lng":0,"x":1},"destination":{"lat":0,"lng":0}}', '{"pickup":null,"destination":null}', '{"pickup":{"lat":1,"lng":1},"pickup":{"lat":2,"lng":2},"destination":{"lat":0,"lng":999}}'].map((b): [string, string, string, string] => ["cas", "POST", "/api/fares", b]),
    ...['{"answer":"MAYBE"}', '{"answer":null}', '{"answer":"accept"}', '{"answer":0}', "{}"].map((b): [string, string, string, string] => ["eli", "PUT", `/api/driver/offers/${offer}`, b]),
    ...['{"while":"PICKED_UP"}', '{"while":null}', "{}", '{"while":0}'].map((b): [string, string, string, string] => ["ada", "POST", `${mine}/cancel`, b]),
    ...['{"session":"x","seq":1,"lat":0,"lng":0}', `{"session":"${newSession()}","seq":0,"lat":0,"lng":0}`, `{"session":"${newSession()}","seq":-1,"lat":0,"lng":0}`, `{"session":"${newSession()}","seq":1.5,"lat":0,"lng":0}`, `{"session":"${newSession()}","seq":99999999999999999999,"lat":0,"lng":0}`, `{"session":"${newSession()}","seq":1,"lat":90,"lng":0}`, `{"session":"${newSession()}","seq":1,"lat":0,"lng":0,"driverId":"dee"}`].map((b): [string, string, string, string] => ["finn", "POST", "/api/driver/position", b]),
    ...['{"name":""}', '{"name":"   "}', `{"name":"${"x".repeat(500)}"}`, '{"name":"Cas","car":"Tank"}', '{"name":"Cas","car":"Tank","plate":"T 1"}', '{"name":"Cas\\u0000"}', '{"name":"C\\u202eas"}', '{"name":"Cas","id":"ada"}'].map((b): [string, string, string, string] => ["cas", "PUT", "/api/me", b]),
    ["dee", "PUT", "/api/me", '{"name":"Dee"}'],
    ["gwen", "POST", "/api/city/concert", '{"riders":100000,"at":{"lat":0,"lng":0}}'], ["gwen", "POST", "/api/city/drivers", '{"count":-1,"around":{"lat":0,"lng":0},"radiusMetres":1,"silentPercent":0}'], ["gwen", "PUT", "/api/city/partners/bank", '{"answering":false}'],
  ];
  for (const [who, method, path, body, type] of bodies) {
    const r = await raw(method, path, as(who), body, type).catch((e) => ({ status: -1, text: String(e.message) }));
    if (!(r.status >= 400 && r.status < 500)) check(false, `${who}: ${method} ${path.replace(id, "<ada's>")} ${body.slice(0, 90)} is refused with 4xx`, `${r.status} ${bodyOf(r.text).slice(0, 200)}`);
    if (r.status >= 400 && !/"code":\s*"/.test(r.text)) check(false, `${who}: ${method} ${path} ${body.slice(0, 60)}: a problem with a code`, r.text.slice(0, 300));
    seen(`${who} ${method} ${path} ${body.slice(0, 60)}`, r.status, r.text);
  }
  console.log("      who Cas and Dee are now:", JSON.stringify(await sql("SELECT id, name, car FROM people WHERE id IN ('cas','dee') ORDER BY id")));
  for (const query of ["limit=0", "limit=51", "limit=x", "limit=-1", "cursor=x", "cursor=" + "A".repeat(5000), "cursor=%00", "limit=1&limit=2", "x=1"]) {
    const a = await call(ada, "GET", `/api/rides?${query}`);
    if (a.status >= 500) check(false, `trips ?${query.slice(0, 40)}`, code(a));
    seen(`trips ?${query.slice(0, 40)}`, a.status, JSON.stringify(a.body));
  }
  for (const query of ["", "lat=x&lng=1", "lat=91&lng=0", `${at}&radiusMetres=0`, `${at}&radiusMetres=50001`, `${at}&radiusMetres=NaN`]) {
    const a = await call(gwen, "GET", `/api/dispatch/drivers?${query}`);
    if (a.status !== 400) check(false, `dispatch/drivers ?${query} is 400`, code(a));
  }
  // Smuggling: a body whose length is said twice, or in two ways.
  for (const headers of [[["Content-Length", "4"], ["Transfer-Encoding", "chunked"]], [["Content-Length", "2"], ["Content-Length", "30"]], [["Transfer-Encoding", "chunked, identity"]]] as [string, string][][]) {
    const r = await raw("POST", "/api/rides", [["X-Acting-As", "cas"], ...headers], "0\r\n\r\nGET /api/dispatch/rides HTTP/1.1\r\nHost: x\r\nX-Acting-As: gwen\r\n\r\n").catch((e) => ({ status: -1, text: e.message }));
    const answers = r.text.split("HTTP/1.1 ").length - 1;
    if (answers > 1 || r.text.includes('"items"')) check(false, "one request, one answer", `${headers.map((h) => h.join(": "))}: ${answers} answers`);
    seen(`smuggling ${headers.map((h) => h.join(": "))}`, r.status, r.text);
  }

  // ── What came back ──
  const byStatus = Object.entries(Object.groupBy(all, (a) => String(a.status))).map(([s, some]) => `${some!.length} x ${s}`).join(", ");
  console.log(`      ${all.length} odd requests: ${byStatus}`);
  for (const a of all.filter((a) => a.status === 200)) console.log(`      200: ${a.what}`);
  for (const a of all) {
    if ((a.status >= 500 && a.status !== 501) || a.status < 0) check(false, `no 5xx and no silence: ${a.what}`, `${a.status} ${a.text.slice(0, 160)}`);
    const text = bodyOf(a.text);
    if (INSIDE.test(text) || secrets.some((s) => text.includes(s))) check(false, `nothing of the inside is told: ${a.what}`, text.slice(0, 200));
  }
  check(adasRow === await rideRow(adas.id), "Ada's row has not changed after all that");
  const bensNow = await ben.ride(bens.id);
  console.log(`      Ben's search meanwhile: ${bensNow.status}, asked ${bensNow.asked}`);

  // Positions: a stranger's phone can't move Dee's car, Dee's own old session neither.
  const before = (await call(ada, "GET", `${mine}/car`)).body.position;
  await call(finn, "POST", "/api/driver/position", { session: newSession(), seq: 5, lat: before.lat + 0.01, lng: before.lng });
  const after = (await call(ada, "GET", `${mine}/car`)).body.position;
  check(Math.abs(after.lat - before.lat) < 0.001, "Finn's ping doesn't move Dee's car");

  // What the public documents tell.
  for (const doc of ["gateway", "ride-service", "location-service", "city"]) {
    const { status, text } = await raw("GET", `/api/docs/${doc}`);
    check(status === 200 && !/"\/internal|"\/maps|"\/push"|X-Caller-Token|X-User-Id/.test(text), `/api/docs/${doc} names nothing internal`, `${status} ${/"\/internal[^"]*|"\/maps[^"]*|X-Caller-Token|X-User-Id/.exec(text)?.[0] ?? ""}`);
  }
  const searches = await call(gwen, "GET", "/api/dispatch/rides?limit=5");
  check(searches.status === 200, "Gwen sees the searches");
  await cas.call("PUT", "/api/me", { name: "Cas" });
  await dee.call("PUT", "/api/me", { name: "Dee", car: "Blue Toyota Corolla", plate: "KRB 104" });
  await ben.cancel(bens.id, "MATCHING");
  for (const step of ["pickup", "complete"]) await attempt(`Dee: ${step}`, () => dee.json("POST", `/api/rides/${adas.id}/${step}`));
  const wrong = [...await audit(scene.began), ...await handedOver()];
  check(!wrong.length, "the tables are right", wrong.slice(0, 5).join("; "));
});
