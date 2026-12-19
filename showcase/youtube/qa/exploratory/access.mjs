// The API, the edge and the upload door called by somebody who doesn't mean well. Every line says what was expected and what came.
//
//   node exploratory/access.mjs          the app must be up, with at least one ready clip of Mara's
import http from "node:http";
import { execFileSync } from "node:child_process";
import { ask, BASE, docker, fingerprint, made, must, open, randomUUID, say, sendPart, sql, ff, until } from "./mischief-tools.mjs";

let wrong = 0;
const check = (what, ok, came) => {
  if (!ok) wrong++;
  say(`${ok ? "ok   " : "WRONG"} ${what}${ok ? "" : `: ${came}`}`);
};
const expect = async (what, status, code, ...call) => {
  const a = await ask(...call);
  const statuses = [status].flat(), codes = [code].flat();
  check(`${what} -> ${a.status} ${a.code ?? ""}`, statuses.includes(a.status) && (code === null || codes.includes(a.code)), `${a.status} ${a.code} instead of ${status} ${code}; trace ${a.trace}; ${a.text.slice(0, 200)}`);
  return a;
};
/** The path exactly as written: fetch would tidy it up. */
const plain = (path, { method = "GET", headers = {}, port = 31100, body } = {}) => new Promise((ok) => {
  const r = http.request({ agent: false, host: "127.0.0.1", port, path, method, headers: { Host: `localhost:${port}`, ...headers } }, (a) => {
    let text = "";
    a.on("data", (d) => (text += d)).on("end", () => ok({ status: a.statusCode, text, headers: a.headers }));
  });
  r.on("error", (e) => ok({ status: 0, text: e.message, headers: {} }));
  r.setTimeout(15_000, () => r.destroy(new Error("no answer in 15 s")));
  r.end(body);
});

const file = made("seven-mb.mp4", (f) => ff("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=25:d=8", "-vf", "noise=alls=60:allf=t,format=yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-b:v", "8M", "-maxrate", "8M", "-bufsize", "8M", f));
const { size, print } = fingerprint(file);
const ready = sql("SELECT id FROM clips WHERE status = 'ready' AND maker = 'mara' LIMIT 1")[0][0];
const upload = (await open("mara", file, "QA access")).json;
const id = upload.clipId;
const body = (more = {}) => ({ title: "QA access", summary: "", sizeBytes: size, fingerprint: print, ...more });

say("── other people's things ──");
for (const who of ["tomas"]) {
  await expect(`${who}: Mara's upload`, 404, "not-found", who, "GET", `/api/uploads/${id}`);
  await expect(`${who}: its addresses`, 404, "not-found", who, "POST", `/api/uploads/${id}/addresses`, { fingerprint: print, parts: [1] });
  await expect(`${who}: a part of it`, 404, "not-found", who, "PUT", `/api/uploads/${id}/parts/1`, { etag: "\"x\"" });
  await expect(`${who}: finish it`, 404, "not-found", who, "POST", `/api/uploads/${id}/finish`);
  await expect(`${who}: discard it`, 404, "not-found", who, "DELETE", `/api/uploads/${id}`);
  await expect(`${who}: look at it`, 404, "not-found", who, "GET", `/api/clips/${id}`);
  await expect(`${who}: watch it`, 404, "not-found", who, "GET", `/api/clips/${id}/watch`);
  await expect(`${who}: its steps`, 404, "not-found", who, "GET", `/api/clips/${id}/steps`);
  await expect(`${who}: open it`, 404, "not-found", who, "POST", `/api/clips/${id}/viewings`);
}
for (const [m, p, b] of [["GET", "/api/bench/clips"], ["GET", "/api/uploads"], ["POST", "/api/uploads", body()], ["POST", `/api/uploads/${id}/finish`], ["DELETE", `/api/uploads/${id}`]])
  await expect(`Ines (a learner): ${m} ${p.replace(id, "<id>")}`, 403, "makers-only", "ines", m, p, b);
await expect("Ines: Mara's steps", 404, "not-found", "ines", "GET", `/api/clips/${ready}/steps`);
await expect("Mara: watch her own unfinished clip", 404, "not-found", "mara", "GET", `/api/clips/${id}/watch`);
await expect("Mara: a position in her own unfinished clip", 404, "not-found", "mara", "PUT", `/api/clips/${id}/position`, { viewing: 1, order: 1, position: 1 });
{
  const a = await ask("ines", "GET", `/api/clips/${ready}`);
  check("what Ines sees of Mara's clip has nothing of the upload", !/fingerprint|uploadId|uploads\//.test(a.text), a.text.slice(0, 300));
}

say("── who is calling ──");
for (const [what, headers] of [["no header", {}], ["empty", { "X-Acting-As": "" }], ["capitals", { "X-Acting-As": "MARA" }], ["two in one", { "X-Acting-As": "mara, tomas" }], ["a path", { "X-Acting-As": "../mara" }],
  ["only X-User-Id", { "X-User-Id": "mara" }], ["a cookie", { Cookie: "user=mara" }], ["a token of one's own", { Authorization: "Bearer x", "X-Caller-Token": "x" }]])
  await expect(what, 401, "not-signed-in", null, "GET", "/api/shelf", undefined, { headers });
await expect("nobody has this id", 401, "person-unknown", "nobody", "GET", "/api/shelf");
{
  const twice = await plain("/api/shelf", { headers: { "X-Acting-As": ["mara", "tomas"] } });
  check("sent twice", twice.status === 401, twice.status);
  const forged = await ask("ines", "GET", "/api/bench/clips", undefined, { headers: { "X-User-Id": "mara" } });
  check("Ines with X-User-Id: mara is still Ines", forged.status === 403, forged.status);
}

say("── paths ──");
const who = { "X-Acting-As": "mara" };
for (const p of ["/internal/clips/waiting", `/internal/clips/${ready}/start`, "/api/../internal/clips/waiting", "/api/%2e%2e/internal/clips/waiting", "/api/..;/internal/clips/waiting", "//internal/clips/waiting", "/api//shelf", "/api/shelf;x=1", "/api/shelf%2f..%2finternal",
  "/actuator", "/actuator/prometheus", "/v3/api-docs", "/storage-events", "/api/docs/../../internal", "/api/docs/nobody", "/api/clips/%00", "/api/clips/x%0d%0aX-Evil:1", "/api/clips/1", `/api/clips/${ready.toUpperCase()}`, `/api/clips/${ready}/`, `/api/clips/${ready}/internal`, "/api/clips/00000000-0000-0000-0000-000000000000",
  "/api/benches/Kiln%20Lane/clips", "/api/benches/kiln-lane/clips?limit=0", "/api/benches/kiln-lane/clips?limit=999999", "/api/benches/kiln-lane/clips?cursor=nonsense", "/api/benches/kiln-lane/clips?cursor=' OR 1=1", `/api/${"a".repeat(6000)}`, `/api/${"a".repeat(12000)}`, "/swagger-ui/../internal"]) {
  const a = await plain(p.replaceAll(" ", "%20"), { headers: who });
  const internal = /"items":\[.*"uploadedAt"|jvm_|http_server_requests/.test(a.text);
  const fine = (a.status >= 400 && a.status < 500) || (a.status === 200 && /<!doctype html/i.test(a.text)) || (a.status === 200 && p.includes(ready.toUpperCase()));
  check(`GET ${p.slice(0, 70).replace(ready, "<id>")} -> ${a.status}${/<!doctype/i.test(a.text) ? " (the page)" : ""}`, fine && !internal, a.text.slice(0, 200));
  for (const m of ["POST", "PUT", "DELETE"]) {
    const b = await plain(p.replaceAll(" ", "%20"), { method: m, headers: who });
    if (b.status >= 500 || b.status < 400) check(`${m} ${p.slice(0, 70)}`, false, `${b.status} ${b.text.slice(0, 200)}`);
  }
}

say("── bodies ──");
const clean = async () => { for (const [old] of sql(`SELECT id FROM clips WHERE maker = 'mara' AND status = 'unfinished' AND id <> '${id}'`)) await must("mara", "DELETE", `/api/uploads/${old}`); };
const announce = (what, more, raw, options = {}) => expect(`announcing: ${what}`, options.status ?? 400, options.code ?? "invalid-request", "mara", "POST", "/api/uploads", raw === undefined ? body(more) : undefined, { raw, headers: options.headers });
for (const [what, more] of [["no bytes", { sizeBytes: 0 }], ["less than none", { sizeBytes: -5 }], ["half a byte", { sizeBytes: 1.5 }], ["a size as text", { sizeBytes: "7" }], ["500 MB and one byte", { sizeBytes: 500 * 1024 * 1024 + 1 }], ["more than a long", { sizeBytes: 1e30 }], ["no size", { sizeBytes: null }],
  ["a title of blanks", { title: "   " }], ["a title of 101", { title: "x".repeat(101) }], ["no title", { title: null }], ["a title with a zero byte", { title: "a\0b" }], ["half a character", { title: "\ud800" }], ["a title that turns around", { title: "a\u202Eb" }], ["a summary of 201", { summary: "x".repeat(201) }],
  ["a fingerprint of nothing", { fingerprint: "" }], ["a fingerprint in capitals", { fingerprint: print.toUpperCase() }], ["a field too many", { status: "ready" }], ["a title that is a list", { title: ["x"] }]]) await announce(what, more);
for (const [what, raw] of [["nothing", ""], ["half of it", '{"title": "x"'], ["a list", "[]"], ["null", "null"], ["the word true", "true"], ["not UTF-8", Buffer.from([0x7b, 0xff, 0xfe])], ["very deep", "[".repeat(20000)]]) await announce(what, {}, raw);
await announce("70 KB", {}, JSON.stringify(body({ summary: "x".repeat(70_000) })), { status: 413, code: "body-too-large" });
await expect("announcing: as a form", 415, "unsupported-media-type", "mara", "POST", "/api/uploads", undefined, { raw: "title=x", headers: { "Content-Type": "application/x-www-form-urlencoded" } });
await clean();
for (const key of ["short", "x".repeat(65), "with blank s", "ключ-ключ"]) {
  const a = await plain("/api/uploads", { method: "POST", headers: { ...who, "Content-Type": "application/json", "Idempotency-Key": Buffer.from(key).toString("latin1") }, body: JSON.stringify(body()) });
  check(`announcing: the key "${key.slice(0, 12)}" -> ${a.status}`, a.status === 400, a.text.slice(0, 200));
}
{
  const key = randomUUID(), headers = { "Idempotency-Key": key };
  const all = await Promise.all(Array.from({ length: 20 }, () => ask("mara", "POST", "/api/uploads", body({ title: "QA twenty at once" }), { headers })));
  const ids = new Set(all.filter((a) => a.status === 201).map((a) => a.json.clipId));
  check(`20 at once under one key -> ${all.map((a) => a.status).sort().join(" ")}, ${ids.size} upload`, ids.size === 1 && all.every((a) => [201, 503].includes(a.status)), all.map((a) => `${a.status} ${a.code}`).join());
  await expect("the same key for another title", 400, "invalid-request", "mara", "POST", "/api/uploads", body({ title: "QA other" }), { headers });
  const tomas = await ask("tomas", "POST", "/api/uploads", body({ title: "QA twenty at once" }), { headers });
  check("the same key from Tomas opens his own", tomas.status === 201 && !ids.has(tomas.json.clipId), `${tomas.status} ${tomas.text.slice(0, 200)}`);
  if (tomas.json?.clipId) await must("tomas", "DELETE", `/api/uploads/${tomas.json.clipId}`);
  const many = await Promise.all(Array.from({ length: 12 }, () => ask("mara", "POST", "/api/uploads", body({ title: "QA one too many" }), { headers: { "Idempotency-Key": randomUUID() } })));
  const unfinished = sql("SELECT count(*) FROM clips WHERE maker = 'mara' AND status IN ('opening', 'unfinished')")[0][0];
  check(`12 more at once -> ${many.filter((a) => a.status === 201).length} opened, ${unfinished} unfinished in all`, unfinished === "3" && many.every((a) => [201, 409].includes(a.status)), many.map((a) => `${a.status} ${a.code}`).join());
  for (const [old] of sql("SELECT id FROM clips WHERE maker = 'mara' AND status = 'unfinished' AND title IN ('QA one too many', 'QA twenty at once')")) await must("mara", "DELETE", `/api/uploads/${old}`);
}

say("── an upload, out of order ──");
await expect("finish with nothing there", 409, "parts-missing", "mara", "POST", `/api/uploads/${id}/finish`);
await expect("a part that isn't there", 409, "part-not-stored", "mara", "PUT", `/api/uploads/${id}/parts/1`, { etag: '"d41d8cd98f00b204e9800998ecf8427e"' });
for (const part of ["0", "3", "-1", "99999", "x", "1.5"]) {
  const a = await ask("mara", "PUT", `/api/uploads/${id}/parts/${part}`, { etag: '"d41d8cd98f00b204e9800998ecf8427e"' });
  check(`part ${part} of 2 -> ${a.status} ${a.code}`, a.status === 400, a.text.slice(0, 200));
}
for (const parts of [[], [0], [3], [1, 1], Array.from({ length: 21 }, (_, i) => i + 1), ["1"], null]) await expect(`addresses for ${JSON.stringify(parts)?.slice(0, 30)}`, 400, "invalid-request", "mara", "POST", `/api/uploads/${id}/addresses`, { fingerprint: print, parts });
await expect("addresses for another file", 409, "different-file", "mara", "POST", `/api/uploads/${id}/addresses`, { fingerprint: "0".repeat(64), parts: [1] });

say("── the upload door ──");
const sent = await sendPart("mara", id, file, 1, print);
const at = new URL(sent.url);
const door = async (what, expected, change, { method = "PUT", headers = {}, bytes = Buffer.alloc(1000) } = {}) => {
  const url = new URL(sent.url);
  change?.(url);
  const a = await plain(url.pathname + url.search, { port: 31123, method, headers: { ...headers, "Content-Length": method === "GET" ? 0 : bytes.length }, body: method === "GET" ? undefined : bytes });
  check(`${what} -> ${a.status}`, [expected].flat().includes(a.status), a.text.slice(0, 300));
  check(`  its answer names no key and no signature`, !/X-Amz|AWSAccessKeyId|video-service|SignatureProvided|StringToSign/i.test(a.text), a.text.slice(0, 400));
  return a;
};
await door("another part's number", 403, (u) => u.searchParams.set("partNumber", "2"));
await door("another clip", 403, (u) => (u.pathname = u.pathname.replace(id, ready)));
await door("another upload", 403, (u) => u.searchParams.set("uploadId", "x"));
await door("no signature", 403, (u) => u.searchParams.delete("X-Amz-Signature"));
await door("a longer life", 403, (u) => u.searchParams.set("X-Amz-Expires", "604800"));
await door("into media/", [403, 404], (u) => (u.pathname = `/clips/media/${ready}/master.m3u8`));
await door("the bucket's list", 403, (u) => ((u.pathname = "/clips"), (u.search = "?list-type=2")), { method: "GET" });
await door("DELETE", 403, null, { method: "DELETE" });
await door("POST", 403, null, { method: "POST" });
await door("GET the file", 403, null, { method: "GET" });
await door("copy from another file", 403, null, { headers: { "x-amz-copy-source": `/clips/uploads/${ready}` } });
await door("7 MB", 413, null, { bytes: Buffer.alloc(7_000_000) });
check("the signature covers uploads/ of this clip alone", at.pathname.endsWith(id), at.pathname);
{
  // A part that is too small, or not the part that was announced: storage has something, but not this file.
  const small = await plain(at.pathname + at.search, { port: 31123, method: "PUT", headers: { "Content-Length": 1000 }, body: Buffer.alloc(1000) });
  check(`part 1 with 1,000 bytes in place of 5 MiB -> ${small.status}`, small.status === 200 || small.status === 400, small.text);
  await sendPart("mara", id, file, 2, print);
  const a = await expect("finish with a part that is too short", 409, "parts-missing", "mara", "POST", `/api/uploads/${id}/finish`);
  check("  and it names part 1", JSON.stringify(a.json?.missing) === "[1]", JSON.stringify(a.json?.missing));
  await sendPart("mara", id, file, 1, print);
  const all = await Promise.all(Array.from({ length: 10 }, (_, i) => ask("mara", i === 5 ? "DELETE" : "POST", `/api/uploads/${id}${i === 5 ? "" : "/finish"}`)));
  const status = sql(`SELECT status FROM clips WHERE id = '${id}'`)[0][0];
  say(`     finish nine times and discard once, all at once -> ${all.map((x) => x.status).join(" ")}, the clip is ${status}`);
  check("  nothing but 202, 404, 409 and 204", all.every((x) => [202, 204, 404, 409].includes(x.status)), all.map((x) => x.code).join());
  if (status !== "discarded") {
    await expect("addresses after the end", 409, "upload-finished", "mara", "POST", `/api/uploads/${id}/addresses`, { fingerprint: print, parts: [1] });
    await expect("discard after the end", 409, "upload-finished", "mara", "DELETE", `/api/uploads/${id}`);
    await door("a part after the end", 404);
    await until("it ends", 120, async () => ["ready", "refused"].includes(sql(`SELECT status FROM clips WHERE id = '${id}'`)[0][0]));
  }
}

say("── the edge ──");
const watch = await must("ines", "GET", `/api/clips/${ready}/watch`);
const w = new URL(watch.playlistUrl);
const [, , token, expires] = w.pathname.split("/");
const otherClip = sql("SELECT id FROM clips WHERE status = 'ready' AND maker = 'tomas' LIMIT 1")[0][0];
for (const [what, expected, path, method] of [
  ["as given", 200, w.pathname], ["another clip with this token", 403, w.pathname.replace(ready, otherClip)], ["a later end", 403, w.pathname.replace(expires, String(Number(expires) + 3600))], ["an end of 0", 403, w.pathname.replace(expires, "0")],
  ["up and out", [400, 403, 404], `/v/${token}/${expires}/${ready}/../${otherClip}/master.m3u8`], ["up and out, encoded", [400, 403, 404], `/v/${token}/${expires}/${ready}/%2e%2e/${otherClip}/master.m3u8`], ["into uploads/", [400, 404], `/v/${token}/${expires}/${ready}/..%2f..%2fuploads%2f${ready}`],
  ["the folder", 404, `/v/${token}/${expires}/${ready}/`], ["a file that isn't there", 404, `/v/${token}/${expires}/${ready}/1080p/index.m3u8`], ["straight to storage's path", 404, `/clips/media/${ready}/master.m3u8`], ["POST", [403, 405], w.pathname, "POST"], ["DELETE", [403, 405], w.pathname, "DELETE"]]) {
  const a = await plain(path, { port: 31140, method });
  check(`${what} -> ${a.status}`, [expected].flat().includes(a.status), a.text.slice(0, 200));
}

say("── positions ──");
const at20 = async (who, viewing, order, position) => ask(who, "PUT", `/api/clips/${ready}/position`, { viewing, order, position });
for (const [what, b] of [["below 0", { viewing: 1, order: 1, position: -1 }], ["not a number", { viewing: 1, order: 1, position: "x" }], ["viewing 0", { viewing: 0, order: 1, position: 1 }], ["viewing 2^53", { viewing: 2 ** 53, order: 1, position: 1 }], ["order 1.5", { viewing: 1, order: 1.5, position: 1 }], ["a person in it", { viewing: 1, order: 1, position: 1, person: "wil" }]])
  await expect(`a position: ${what}`, 400, "invalid-request", "ines", "PUT", `/api/clips/${ready}/position`, b);
{
  const v = (await must("ines", "POST", `/api/clips/${ready}/viewings`)).viewing;
  const many = await Promise.all(Array.from({ length: 60 }, (_, i) => i + 1).sort(() => Math.random() - 0.5).map((order) => at20("ines", v, order, 4 + order / 10)));
  const end = await at20("ines", v, 1, 5);
  check(`60 reports of one viewing in any order: the last one counts (${end.json?.position})`, many.every((a) => a.status === 200) && end.json?.position === 10, `${end.text}`);
  const wil = await must("wil", "GET", "/api/positions");
  check("Wil sees nothing of it", !wil.items.some((i) => i.clip.id === ready && i.position === 10), JSON.stringify(wil.items.map((i) => i.position)));
  const huge = await at20("ines", v, 61, 1e15);
  check(`far past the end is cut to the clip's length (${huge.json?.position})`, huge.json?.position === watch.lengthSeconds, huge.text);
}

say("── other addresses ──");
for (const [what, port, path] of [["Temporal's UI", 31127, "/"], ["Jaeger", 31130, "/"]]) say(`     ${what}: ${(await plain(path, { port })).status} (meant to be open, on this machine only)`);
const ports = docker("ps", "--filter", "label=com.docker.compose.project=showcase-youtube", "--format", "{{.Names}} {{.Ports}}");
check("every published port is on 127.0.0.1", !/0\.0\.0\.0:|\[::\]:|:::/.test(ports), ports);
for (const [s, what, script] of [["processing-service", "no way out", "timeout 4 bash -c '</dev/tcp/1.1.1.1/443' 2>&1 && echo OPEN || echo closed"], ["processing-service", "no Postgres", "timeout 4 bash -c '</dev/tcp/postgres/5432' 2>/dev/null && echo OPEN || echo closed"], ["processing-service", "no Redis", "timeout 4 bash -c '</dev/tcp/redis/6379' 2>/dev/null && echo OPEN || echo closed"], ["processing-service", "no actuator of video-service", "timeout 4 bash -c '</dev/tcp/video-service/31151' 2>/dev/null && echo OPEN || echo closed"]]) {
  const out = execFileSync("docker", ["exec", `showcase-youtube-${s}-1`, "bash", "-c", script], { encoding: "utf8" }).trim();
  check(`${s}: ${what} (${out})`, /closed$/.test(out), out);
}
{
  const a = await ask(null, "GET", "/");
  say(`     the page's policy: ${a.headers.get("content-security-policy")}`);
  check("the page can't be put into another one", /frame-ancestors 'none'/.test(a.headers.get("content-security-policy") ?? "") || a.headers.get("x-frame-options") === "DENY", "no such header");
}
say(wrong ? `${wrong} WRONG` : "all as expected");
process.exit(wrong ? 1 : 0);
