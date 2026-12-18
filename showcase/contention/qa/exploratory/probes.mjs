// Exploratory (QA 2026-12-18): odd inputs and paths. Every refusal should be a 4xx ProblemDetail, and nothing a 5xx.
// node probes.mjs
import net from "node:net";
import { B, books, call, check, done, event, hold, sql } from "./lib.mjs";
const e = await event("probes", 3, 10, 10), other = await event("bigger", 30, 10), none = await event("standing only", 0, 0, 5);
const H = `/api/events/${e}/holds`;
const before = sql("SELECT count(*) FROM orders")[0][0];
const bad = async (what, want, method, path, body, raw) => {
  const r = await call(method, path, body, raw);
  check(`${what} -> ${want}`, [want].flat().includes(r.status) && r.type?.includes("problem+json"), `${r.status} ${r.type?.split(";")[0]} ${r.json?.detail ?? r.text.slice(0, 100)}${r.trace ? "" : " (no trace id)"}`);
};
for (const v of [0, -1, 1.5, 5, 1e30, "2", true, [1], 99999999999999]) await bad(`standing ${JSON.stringify(v)}`, 400, "POST", H, { buyer: "alice", standing: v });
for (const v of [-1, 1.5, 5, "2"]) await bad(`bestAvailable ${JSON.stringify(v)}`, 400, "POST", H, { buyer: "alice", bestAvailable: v });
for (const v of [["A1", "A1"], ["A1", "A01"], ["A99"], ["D1"], ["AD1"], ["a1"], ["A0"], [""], [null], [1], "A1", ["A1", "A2", "A3", "A4", "A5"], ["A1'; DROP TABLE seats;--"]]) await bad(`seats ${JSON.stringify(v)}`, 400, "POST", H, { buyer: "alice", seats: v });
await bad("seat of a bigger event (T5)", 400, "POST", H, { buyer: "alice", seats: ["T5"] });
await bad("seats and best available", 400, "POST", H, { buyer: "alice", seats: ["A1"], bestAvailable: 1 });
await bad("3 seats + 2 standing", 422, "POST", H, { buyer: "alice", seats: ["A1", "A2", "A3"], standing: 2 });
await bad("seats of a standing-only event", 400, "POST", `/api/events/${none}/holds`, { buyer: "alice", seats: ["A1"] });
await bad("standing of a seated event", 400, "POST", `/api/events/${other}/holds`, { buyer: "alice", standing: 1 });
for (const v of [null, "", "Alice", "a b", "x".repeat(41), "alice\n", "\u0000", "ålice"]) await bad(`buyer ${JSON.stringify(v)?.slice(0, 20)}`, 400, "POST", H, { buyer: v, seats: ["A1"] });
for (const raw of ["", "{", "[]", "null", "\"x\""]) await bad(`body ${raw || "(empty)"}`, 400, "POST", H, undefined, raw);
await bad("unknown event", 404, "POST", "/api/events/999999999/holds", { buyer: "alice", standing: 1 });
for (const id of ["abc", "1.5", "99999999999999999999"]) await bad(`event id ${id}`, 400, "GET", `/api/events/${id}`);
for (const id of ["-1", "0"]) await bad(`event id ${id}`, 404, "GET", `/api/events/${id}`);
await bad("unknown order", 404, "POST", "/api/orders/00000000-0000-0000-0000-000000000000/pay", { buyer: "alice" });
await bad("order id not a uuid", 400, "GET", "/api/orders/zzz?buyer=alice");
await bad("order without a buyer", 400, "GET", "/api/orders/00000000-0000-0000-0000-000000000000");
for (const l of [0, -1, 201, "x"]) await bad(`limit ${l}`, 400, "GET", `/api/events?limit=${l}`);
for (const b of [{ name: "x", rows: 51, seatsPerRow: 1 }, { name: "x", rows: 1, seatsPerRow: 61 }, { name: "x", rows: 1 }, { name: "x", standing: 100001 }, { name: "x", rows: -1 }, { name: " ", standing: 1 }, { name: "x".repeat(81), standing: 1 }, { name: 5, standing: 1 }, { standing: 1 }]) await bad(`event ${JSON.stringify(b).slice(0, 50)}`, 400, "POST", "/api/events", b);
await bad("event name with a NUL character", 400, "POST", "/api/events", { name: "a\u0000b", standing: 1 });
await bad("event name of em spaces", 400, "POST", "/api/events", { name: "\u2003\u2003", standing: 1 });
await bad("DELETE an event", 405, "DELETE", `/api/events/${e}`);
await bad("no such route", 404, "GET", "/api/nothing");
await bad("body of 70 KB", 413, "POST", H, { buyer: "alice", seats: ["A1"], pad: "x".repeat(70_000) });
// what fetch would normalize or refuse to send goes over a plain socket
const raw = (head, body = "") => new Promise((ok) => {
  const s = net.connect(Number(new URL(B).port || 80), new URL(B).hostname, () => s.write(head + body)); let t = "";
  s.on("data", (d) => (t += d)); s.on("close", () => ok(t)); s.on("error", () => ok(t)); s.setTimeout(4000, () => s.destroy());
});
const req = (path) => raw(`GET ${path} HTTP/1.1\r\nHost: ${new URL(B).host}\r\nConnection: close\r\n\r\n`);
for (const p of ["/api/events/%2F1", "/api/events/..%2f..%2factuator", "/api/../actuator/env", "/api/events/./1", "/api/events/%2e%2e/x", "/api/events;x=1/1", "/api/events/1%00", "/api/events/\\..\\x"]) {
  const t = await req(p);
  check(`GET ${p} -> 400 ProblemDetail`, /^HTTP\/1.1 400/.test(t) && /problem\+json/i.test(t), t.split("\r\n")[0] + " " + (t.split("\r\n\r\n")[1] ?? "").slice(0, 130).replace(/\s+/g, " "));
}
for (const p of ["/actuator/env", "/actuator/health", "//actuator/health"]) check(`GET ${p} on the public port is not there`, !/^HTTP\/1.1 200/.test(await req(p)), (await req(p)).split("\r\n")[0]);
const chunk = "x".repeat(80_000);
let t = await raw(`POST ${H} HTTP/1.1\r\nHost: ${new URL(B).host}\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n`, `${(chunk.length + 12).toString(16)}\r\n{"buyer":"${chunk}"}\r\n0\r\n\r\n`);
check("chunked body of 80 KB -> 413", /^HTTP\/1.1 413/.test(t), t.split("\r\n")[0]);
check("no order came out of any of it", sql("SELECT count(*) FROM orders")[0][0] === before);
const ok = await hold(e, "alice", { seats: ["A1", "B2"], standing: 2 });
check("and a normal hold still works", ok.status === 201);
await books(e, "probes");
done();
