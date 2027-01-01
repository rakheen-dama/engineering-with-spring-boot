import http from "node:http";
import { ask, BASE, K3D, metric, metrics, newProduct, redis, sql } from "./lib.mjs";

// Odd ids, paths, bodies and texts. Prints every answer; FAIL: a 5xx, an answer that isn't a problem, or a stored surprise.

const { host, port } = new URL(BASE);                    // to this machine, with its name as the Host
const raw = (method, path, body, headers = { "Content-Type": "application/json" }) => new Promise((resolve) => {
  const began = performance.now();
  const r = http.request({ host: "127.0.0.1", port, method, path, headers: { Host: host, ...headers }, timeout: 15_000 }, (res) => {
    let text = ""; res.on("data", (d) => (text += d)).on("end", () => { let json; try { json = JSON.parse(text); } catch { json = null; } resolve({ status: res.statusCode, type: res.headers["content-type"], json, text, trace: res.headers["x-trace-id"], ms: Math.round(performance.now() - began) }); });
  });
  r.on("timeout", () => r.destroy(new Error("timeout"))).on("error", (e) => resolve({ status: 0, text: e.message, json: null, ms: Math.round(performance.now() - began) }));
  if (body !== undefined) r.write(body);
  r.end();
});
const show = (ok, what, a, more = "") => { console.log(`${ok ? "ok  " : "FAIL"} ${what}: ${a.status} ${(a.json?.detail ?? a.text ?? "").slice(0, 110)} ${a.ms} ms ${more}`); if (!ok) process.exitCode = 1; };
const refused = (a) => a.status >= 400 && a.status < 500 && a.type?.startsWith("application/problem+json");

const p = await newProduct("inputs");
// On k3d Envoy stands in front: it refuses %00 itself (a bare 400), and resolves dot segments before it passes a path on.
const byEnvoy = (path, a) => K3D && (path.includes("%00") ? a.status === 400 : path.includes("/../") && a.status === 200 && a.json?.product?.id === 2);
console.log("== ids and paths");
for (const id of ["0", "-1", "9223372036854775807", "9223372036854775808", "1e3", "1.0", "abc", "", "%20", "%31%00", "null", "1%2Fcheck", "1%252Fcheck", "..%2F1", "%2e%2e/1", "1;x=1", "1/../2", "1//", "//1", "%ff", "1%0d%0aX:y", "0x10000000", "%EF%BC%99%EF%BC%99%EF%BC%99%EF%BC%99%EF%BC%99%EF%BC%99", "1?format=xml", "1".repeat(7000)])
{ const a = await raw("GET", `/api/products/${id}`); show(id === "1?format=xml" ? a.status === 200 : refused(a) || byEnvoy(id, a), `GET /api/products/${id.slice(0, 40)}`, a); }
for (const id of ["0x1", "%31", "+1", "01", "%EF%BC%91"]) { const a = await raw("GET", `/api/products/${id}`); show(a.status === 200 || refused(a), `GET /api/products/${id} (another way to write 1)`, a, `product ${a.json?.product?.id}`); }
for (const q of ["", "category=nope", "category=pots&order=name", "category=pots&limit=0", "category=pots&limit=101", "category=pots&limit=x", "category=pots&after=1", "category=pots&after=99999.99_999999999999999999", "category=pots&after=", "category=pots&after=%27%20OR%201=1", "category=pots&category=seeds"])
{ const a = await raw("GET", `/api/products?${q}`); show(a.status === 200 || refused(a), `GET /api/products?${q}`, a, a.json?.products ? `${a.json.products.length} rows` : ""); }
for (const q of ["before=-1", "before=x", "before=9223372036854775808", "limit=0", "limit=101"]) { const a = await raw("GET", `/api/products/1/reviews?${q}`); show(a.status === 200 || refused(a), `older reviews ?${q}`, a); }
for (const s of ["A", "a%20b", "%C3%A9", "a".repeat(41), "-a", "a%0a", "a%2Fb", "%00"]) { const a = await raw("PUT", `/api/products/${p}/reviews/${s}`, `{"rating":3,"comment":""}`); show(refused(a) || byEnvoy(s, a), `review as ${s.slice(0, 20)}`, a); }
for (const [m, path] of [["POST", `/api/products/${p}`], ["DELETE", `/api/products/${p}`], ["PATCH", `/api/products/${p}/price`], ["TRACE", "/api/products/1"], ["GET", "/api/nothing"], ["GET", "/actuator/health"], ["GET", "/actuator/env"], ["GET", "/static/../application.yaml"], ["GET", "/application.yaml"], ["GET", "/BOOT-INF/classes/application.yaml"]])
{ const a = await raw(m, path); show(a.status >= 400 && a.status < 500, `${m} ${path}`, a); }

console.log("== bodies");
const price = (v) => raw("PUT", `/api/products/${p}/price`, `{"price":${v}}`);
for (const v of ["0", "0.001", "-1", "100000", "99999.995", "1.999", "\"5\"", "null", "true", "[5]", "{}", "NaN", "1e400", "1e-400", "1e2147483647", "1e-2147483648", "9".repeat(900), "9".repeat(2000), "0." + "0".repeat(900) + "1"]) { const a = await price(v); show(refused(a), `price ${v.slice(0, 20)}${v.length > 20 ? `… (${v.length})` : ""}`, a); }
for (const v of ["0.01", "99999.99", "1e1", "12.340", "5"]) { const a = await price(v); show(a.status === 200 || refused(a), `price ${v}`, a, `now ${sql(`SELECT price FROM products WHERE id = ${p}`)}`); }
const review = (body, h) => raw("PUT", `/api/products/${p}/reviews/odd`, body, h);
for (const [what, body, h] of [["no body", undefined], ["empty", ""], ["not JSON", "{"], ["an array", "[]"], ["null", "null"], ["rating 0", `{"rating":0,"comment":""}`], ["rating 6", `{"rating":6,"comment":""}`], ["rating 4.5", `{"rating":4.5,"comment":""}`], ["rating '4'", `{"rating":"4","comment":""}`],
  ["rating 1e20", `{"rating":1e20,"comment":""}`], ["no comment", `{"rating":4}`], ["comment 1", `{"rating":4,"comment":1}`], ["1,001 characters", JSON.stringify({ rating: 4, comment: "x".repeat(1001) })], ["NUL", `{"rating":4,"comment":"a\\u0000b"}`], ["XML", "<a/>", { "Content-Type": "application/xml" }], ["no type", `{"rating":4,"comment":""}`, {}], ["70 KB", JSON.stringify({ rating: 4, comment: "x".repeat(70_000) })],
  ["70 KB, chunked", JSON.stringify({ rating: 4, comment: "x".repeat(70_000) }), { "Content-Type": "application/json", "Transfer-Encoding": "chunked" }], ["deep", "[".repeat(30_000)], ["invalid UTF-8", Buffer.from([0x7b, 0x22, 0x72, 0xff, 0x22, 0x3a, 0x31, 0x7d])]]) { const a = await review(body, h); show(refused(a), what, a); }

console.log("== texts: what is stored is what was sent, or it is refused");
const kept = async (what, comment) => {
  const a = await raw("PUT", `/api/products/${p}/reviews/text`, comment);
  if (refused(a)) return show(true, what, a);
  const sent = JSON.parse(comment).comment, page = await ask("GET", `/api/products/${p}`), shown = page.json?.product?.newest.find((r) => r.shopper === "text")?.comment;
  show(a.status < 300 && shown === sent, what, a, `shown ${JSON.stringify(shown)?.slice(0, 60)}, sent ${JSON.stringify(sent).slice(0, 60)}`);
};
await kept("emoji, 500", JSON.stringify({ rating: 4, comment: "🌱".repeat(500) }));
await kept("emoji, 501 (1,002 units)", JSON.stringify({ rating: 4, comment: "🌱".repeat(501) }));
await kept("combining marks and zero width", JSON.stringify({ rating: 4, comment: "e\u0301\u200bz\u2060" }));
await kept("newlines", JSON.stringify({ rating: 4, comment: "a\r\n\nb\tc" }));
await kept("half a character", `{"rating":4,"comment":"a\\ud800b"}`);
await kept("right-to-left override", JSON.stringify({ rating: 4, comment: "a\u202eb" }));
const add = async (what, o) => { const a = await raw("POST", "/api/products", JSON.stringify({ sku: `ODD-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 5)}`, name: "n", description: "d", price: 5, category: "pots", ...o })); return [what, a]; };
for (const [what, a] of [await add("a name of U+2003 only", { name: "\u2003" }), await add("a name of U+200B only", { name: "\u200b" }), await add("a name of U+3164 only", { name: "\u3164" }), await add("a name of U+FFA0 only", { name: "\uffa0" }), await add("a description of U+3164 only", { description: "\u3164\u3164" }), await add("a description of U+3000 only", { description: "\u3000" }), await add("a name with U+202E", { name: "Pot \u202eevil" })]) show(refused(a), what, a, JSON.stringify(a.json?.product?.name));
for (const [what, a] of [await add("name of 201", { name: "x".repeat(201) }), await add("description of 2,001", { description: "x".repeat(2001) }), await add("SKU of 41", { sku: "x".repeat(41) }), await add("SKU with a blank", { sku: "a b" }), await add("category that isn't", { category: "boats" }), await add("category null", { category: null })]) show(refused(a), what, a);
const sku = `TWICE-${Date.now()}`;
const twenty = await Promise.all(Array.from({ length: 20 }, () => add("", { sku })));
show(twenty.filter(([, a]) => a.status === 201).length === 1 && twenty.every(([, a]) => a.status === 201 || a.json?.code === "sku-taken"), "one SKU sent 20 times at once: added once", twenty.at(-1)[1]);

console.log("== the demo route");
const id = "00000000-0000-0000-0000-000000000000";
for (const [m, path, body] of [["POST", "/api/demo-visitors/runs", `{"scenario":"at-once","productId":1,"visitors":301}`], ["POST", "/api/demo-visitors/runs", `{"scenario":"at-once","productId":"http://postgres:5432/"}`], ["POST", "/api/demo-visitors/runs", "{}"], ["POST", "/api/demo-visitors/runs", "x".repeat(70_000)], ["GET", `/api/demo-visitors/runs/${id}`], ["GET", `/api/demo-visitors/runs/..%2F..%2Factuator%2Fhealth`], ["GET", "/api/demo-visitors/runs/%252e%252e%252factuator"], ["GET", "/api/demo-visitors/runs"], ["GET", "/api/demo-visitors/../actuator/health"], ["GET", "/api/demo-visitors//runs/1"], ["GET", "/api/demo-visitors/runs/http:%2F%2Fredis:6379"], ["GET", "/api/demo-visitors/actuator/env"]])
{ const a = await raw(m, path, body); show(refused(a), `${m} ${path} ${(body ?? "").slice(0, 60)}`, a); }
const headers = { "Content-Type": "application/json", ...(K3D ? {} : { Host: "evil.example" }), "X-Forwarded-Host": "evil.example", "X-Forwarded-For": "1.2.3.4", Cookie: "a=" + "x".repeat(9000) };
{ const a = await raw("GET", "/api/products/1", undefined, headers); show(a.status >= 400 && a.status < 500, "9 KB of cookies", a); }

console.log("== what a cached read costs");
const before = { hmget: Number(/cmdstat_hmget:calls=(\d+)/.exec(redis("INFO", "commandstats"))?.[1] ?? 0), all: Number(/total_commands_processed:(\d+)/.exec(redis("INFO", "stats"))[1]) };
await ask("GET", `/api/products/${p}`);
const hikari = () => metric("hikaricp_connections_acquire_seconds_count");        // of every instance
const instances = [...(await metrics()).matchAll(/^hikaricp_connections_acquire_seconds_count\{/gm)].length;
await new Promise((r) => setTimeout(r, 1100));
const mid = { c: redis("INFO", "commandstats"), a: await hikari(), t: Date.now() };
for (let i = 0; i < 500; i++) await ask("GET", `/api/products/${p}`);
const end = { c: redis("INFO", "commandstats"), a: await hikari(), t: Date.now() };
const calls = (t) => Object.fromEntries([...t.matchAll(/cmdstat_([a-z|_-]+):calls=(\d+)/g)].map((m) => [m[1], Number(m[2])]));
const [c1, c2] = [calls(mid.c), calls(end.c)];
const diff = Object.fromEntries(Object.keys(c2).map((k) => [k, c2[k] - (c1[k] ?? 0)]).filter(([, v]) => v));
const seconds = (end.t - mid.t) / 1000;
show(diff.hmget === 500 && end.a - mid.a <= (seconds * 2 + 3) * instances, "500 cached reads", { status: 200, text: JSON.stringify(diff), ms: end.t - mid.t }, `${end.a - mid.a} connections taken in ${seconds.toFixed(1)} s (${instances} instance(s), the sweeper of each takes one a second)`);
