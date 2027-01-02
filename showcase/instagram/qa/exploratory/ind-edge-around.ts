// Independent QA, run 2: other ways to decide for others what the edge keeps. For each a fresh file; the strange request first, then the plain one, compared with what storage has. Not a journey.
//   node exploratory/ind-edge-around.ts
import { connect } from "node:net";
import { createHash } from "node:crypto";
import { photo, video } from "../support/files.ts";
import { draftNow, sendParts, announce } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { exec } from "../support/infra.ts";
import { files } from "../support/storage.ts";
import { check, main } from "./lib.ts";
const plain = (lines: string[], cutAfter = 0) => new Promise<string>((ok) => { const s = connect(31140, "127.0.0.1", () => s.write(lines.join("\r\n") + "\r\n\r\n")); let t = Buffer.alloc(0); s.on("data", (d) => { t = Buffer.concat([t, d]); if (cutAfter && t.length > cutAfter) s.destroy(); }).on("close", () => ok(t.toString("latin1").split("\r\n\r\n")[0])).on("error", () => ok("closed")); setTimeout(() => s.destroy(), 4000); });
await main({}, async (scene) => {
  const { ben } = scene.people; const Q = "response-content-encoding=gzip&response-content-type=text/html&partNumber=1";
  const WAYS: [string, (p: string) => string[], number?][] = [
    ["?query", (p) => [`GET ${p}?${Q} HTTP/1.1`]], ["??query", (p) => [`GET ${p}??${Q} HTTP/1.1`]], ["%3Fquery", (p) => [`GET ${p}%3F${Q} HTTP/1.1`]], ["%253F", (p) => [`GET ${p}%253F${Q} HTTP/1.1`]], ["?%3F", (p) => [`GET ${p}?%3F${Q} HTTP/1.1`]], ["#", (p) => [`GET ${p}#?${Q} HTTP/1.1`]], [";", (p) => [`GET ${p};${Q} HTTP/1.1`]], ["%0A at the end", (p) => [`GET ${p}%0A HTTP/1.1`]], ["%0A?query", (p) => [`GET ${p}%0A?${Q} HTTP/1.1`]], ["%00", (p) => [`GET ${p}%00 HTTP/1.1`]], ["&", (p) => [`GET ${p}&${Q} HTTP/1.1`]],
    ["HEAD first", (p) => [`HEAD ${p} HTTP/1.1`]], ["HEAD with a query", (p) => [`HEAD ${p}?${Q} HTTP/1.1`]], ["a range", (p) => [`GET ${p} HTTP/1.1`, "Range: bytes=0-9"]], ["a range and a query", (p) => [`GET ${p}?${Q} HTTP/1.1`, "Range: bytes=5-"]], ["a strange range", (p) => [`GET ${p} HTTP/1.1`, "Range: bytes=99999999-"]], ["If-None-Match", (p) => [`GET ${p} HTTP/1.1`, 'If-None-Match: *', "If-Modified-Since: Fri, 01 Jan 2100 00:00:00 GMT"]], ["storage's own headers", (p) => [`GET ${p} HTTP/1.1`, "x-amz-checksum-mode: ENABLED", "Accept-Encoding: gzip", "Referer: x", "Origin: http://evil.example"]],
    ["POST saying GET", (p) => [`POST ${p}?${Q} HTTP/1.1`, "X-HTTP-Method-Override: GET", "Content-Length: 0"]], ["an address with a host", (p) => [`GET http://localhost:31140${p}?${Q} HTTP/1.1`]], ["/./", (p) => [`GET ${p.replace("/media/", "/media/./")}?${Q} HTTP/1.1`]], ["//", (p) => [`GET /${p}?${Q} HTTP/1.1`]], ["hung up half way", (p) => [`GET ${p} HTTP/1.1`], 400],
  ];
  const sent = []; for (let i = 0; i * 6 < WAYS.length + 6; i++) { const d = await scene.sends("ben", await photo("ind-edge", { seed: 200 }), `edge ${i}`); await scene.posted("ben", d.draft, 60); sent.push(d.draft); }
  const all = (await Promise.all(sent.map((d) => files(`media/${d}/`)))).flat(); const sum = (b: Buffer) => createHash("sha256").update(b).digest("hex").slice(0, 12);
  const compare = async (what: string, key: string, kind: string) => { const a = await raw(`http://localhost:31140/${key}`), b = await raw(`http://localhost:31140/${key}`); const real = (await exec("rustfs", ["sh", "-c", `curl -sS --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/halfstop/$1" | sha256sum`, "sh", key])).slice(0, 12);
    for (const r of [a, b]) if (!(r.status === 200 && r.headers["content-type"] === kind && !r.headers["content-encoding"] && !r.headers["content-disposition"] && sum(r.body) === real)) return check(false, `${what}: everybody else gets the file as it is`, `${r.status} ${r.headers["content-type"]} ${r.headers["content-encoding"]} ${sum(r.body)} instead of ${real}`); return check(true, `${what}: everybody else gets the file as it is`, `${a.headers["x-cache-status"]}, ${b.headers["x-cache-status"]}`); };
  for (const [i, [what, lines, cut]] of WAYS.entries()) { const key = all[i]; const head = await plain([...lines(`/${key}`), "Host: localhost:31140", "Connection: close"], cut); await compare(`${what} (${head.slice(9, 12)}${/x-cache-status: (\w+)/i.exec(head)?.[1] ?? ""})`, key, key.endsWith("webp") ? "image/webp" : "image/jpeg"); }
  const f = await scene.sends("ben", await video("ind-edge", 6, 181), "edge film"); await scene.posted("ben", f.draft, 60); const names = await files(`media/${f.draft}/`);
  for (const key of names.filter((n) => /m3u8|m4s|mp4$/.test(n))) await raw(`http://localhost:31140/${key}?${Q}`);
  let wrong = 0; for (const key of names.filter((n) => /m3u8|m4s|mp4$/.test(n))) { const r = await raw(`http://localhost:31140/${key}`); if (r.status !== 200 || r.headers["content-encoding"] || /html/.test(String(r.headers["content-type"]))) wrong++; } check(!wrong, "a film's playlists and pieces, each asked for with a query first", `${names.length} files, ${wrong} wrong`);
  const d = (await announce(ben, await photo("ind-edge", { seed: 200 }), scene.caption("door"))).body.id; scene.remember(ben, d); const p = await photo("ind-edge", { seed: 200 }); const { items } = await ben.json("POST", `/api/drafts/${d}/addresses`, { fingerprint: p.fingerprint, parts: [1] });
  for (const more of ["&response-content-type=text/html", "&partNumber=2", "&x-amz-acl=public-read", "&acl"]) { const r = await raw(items[0].url + more, { method: "PUT", body: "x" }); check(r.status === 403, `the door, with ${more}: refused`, r.status); } await sendParts(ben, d, p, [1]); check((await ben.call("POST", `/api/drafts/${d}/finish`)).status === 202, "and the real one still works"); void draftNow;
});
