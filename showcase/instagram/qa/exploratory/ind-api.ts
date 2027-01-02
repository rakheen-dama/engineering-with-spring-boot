// Independent QA: the API as it shouldn't be used. Odd bodies, limits, cursors and paths; an upload address for another part, another size, after finish; discarding in the
// same moment as finishing; the same key twice. Not a journey.
//   node exploratory/ind-api.ts
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { connect } from "node:net";
import { sameMoment, send } from "../support/api.ts";
import { DOOR_URL, EDGE_URL } from "../support/env.ts";
import { photo, video, PART } from "../support/files.ts";
import { announce, draftNow, sendParts } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { postsOfDraft } from "../support/rows.ts";
import { files } from "../support/storage.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";

const file = await photo("ind-api", { seed: 171 });
await main({ ana: ["ben"] }, async (scene) => {
  const { ana, ben, cleo } = scene.people;
  const body = (more = {}) => ({ kind: "photo", caption: scene.caption("x"), sizeBytes: file.bytes, fingerprint: file.fingerprint, ...more });
  const key = () => ({ headers: { "Idempotency-Key": randomUUID() } });
  const ask = async (what: string, ok: number | number[], p: Promise<any>) => {
    const a = await p.catch((e) => ({ status: 0, body: { code: e.message } }));
    check([ok].flat().includes(a.status), `${what}: ${[ok].flat().join(" or ")}`, `${a.status} ${a.body?.code ?? ""} ${JSON.stringify(a.body?.errors ?? "")} ${a.trace ?? ""}`);
    return a;
  };
  const made = async (what: string, more: object) => {
    const a = await ask(what, [200, 201], ben.call("POST", "/api/drafts", body(more), key()));
    if (a.body?.id) { scene.remember(ben, a.body.id); await ben.call("DELETE", `/api/drafts/${a.body.id}`); }
    return a;
  };
  const no = (what: string, more: object, status = 400) => ask(what, status, ben.call("POST", "/api/drafts", body(more), key()));

  // ── Announcing ──
  await no("0 bytes", { sizeBytes: 0 }); await no("-1 bytes", { sizeBytes: -1 }); await no("1.5 bytes", { sizeBytes: 1.5 }); await no("bytes as text", { sizeBytes: "12" }); await no("1 byte over 8 MB", { sizeBytes: 8 * 1048576 + 1 });
  await no("huge number", { sizeBytes: 1e30 }); await no("video over 200 MB", { kind: "video", sizeBytes: 200 * 1048576 + 1 }); await no("another kind", { kind: "story" }); await no("kind PHOTO", { kind: "PHOTO" }); await no("kind 0", { kind: 0 });
  await no("no fingerprint", { fingerprint: undefined }); await no("fingerprint in capitals", { fingerprint: file.fingerprint.toUpperCase() }); await no("unknown field", { postId: randomUUID() }); await no("caption as a list", { caption: ["a"] });
  await no("2,001 characters", { caption: "a".repeat(2001) });
  await made("exactly 8 MB", { sizeBytes: 8 * 1048576 });
  const odd = `<script>alert(1)</script><img src=x onerror=alert(2)> "quotes" & \u202Eright to left\u202C صورة 🌊👨‍👩‍👧‍👦 \u0000?`;
  await ask("a caption with a NUL", [201, 400], ben.call("POST", "/api/drafts", body({ caption: odd }), key())).then((a) => a.body?.id && ben.call("DELETE", `/api/drafts/${a.body.id}`));
  const long = await made("2,000 characters, three bytes each", { caption: "\u6f22".repeat(2000) });
  if (long.body?.caption) check(long.body.caption.length === 2000, "… and they come back whole", long.body.caption.length);
  await made("1,000 emoji (2,000 of Java's characters)", { caption: "🌊".repeat(1000) });
  await ask("half an emoji", [201, 400], ben.call("POST", "/api/drafts", body({ caption: "\ud83c" }), key())).then((a) => a.body?.id && ben.call("DELETE", `/api/drafts/${a.body.id}`));
  await ask("no key", 400, ben.call("POST", "/api/drafts", body()));
  for (const k of ["", "x", "a b", "x".repeat(300), "a\tb"]) await ask(`key ${JSON.stringify(k.slice(0, 5))} (${k.length})`, [400, 201], ben.call("POST", "/api/drafts", body(), { headers: { "Idempotency-Key": k } })).then((a) => a.body?.id && ben.call("DELETE", `/api/drafts/${a.body.id}`));
  await ask("not JSON", 400, send({ as: "ben", method: "POST", path: "/api/drafts", body: "x", headers: { "Idempotency-Key": randomUUID() } }));
  await ask("an array", 400, ben.call("POST", "/api/drafts", [], key()));
  await ask("as text/plain", 415, ben.call("POST", "/api/drafts", body(), { headers: { "Idempotency-Key": randomUUID(), "Content-Type": "text/plain" } }));
  await ask("20 KB", 413, ben.call("POST", "/api/drafts", body({ caption: "a".repeat(20_000) }), key()));
  const k = { headers: { "Idempotency-Key": randomUUID() } };
  const one = await ask("a key", 201, ben.call("POST", "/api/drafts", body(), k));
  await ask("the same key, another caption", 400, ben.call("POST", "/api/drafts", body({ caption: "another" }), k));
  const hers = await ask("the same key of another person", 201, cleo.call("POST", "/api/drafts", body(), k));
  check(one.body.id !== hers.body.id, "… is another draft");
  await cleo.call("DELETE", `/api/drafts/${hers.body.id}`);
  await ask("discard", 204, ben.call("DELETE", `/api/drafts/${one.body.id}`));
  await ask("discard again", [204, 404], ben.call("DELETE", `/api/drafts/${one.body.id}`));
  await ask("the key of a discarded draft", 404, ben.call("POST", "/api/drafts", body(), k));

  // ── Feeds, people ──
  for (const q of ["limit=0", "limit=-1", "limit=51", "limit=1000000", "limit=x", "limit=", "cursor=x", "cursor=", `cursor=${randomUUID()}`, `cursor=${randomUUID()}'--`, "limit=2&limit=3", "foo=1"]) {
    const a = await ana.call("GET", `/api/feed?${q}`);
    check([200, 400].includes(a.status), `feed?${q.slice(0, 20)}: an answer or a 400`, `${a.status} ${a.body?.items?.length ?? ""} ${JSON.stringify(a.body?.errors ?? "")}`);
  }
  await ask("follow oneself", [400, 404, 409], ana.call("PUT", "/api/people/ana/follow"));
  check(!(await ana.json("GET", "/api/people/ana")).followedByMe, "Ana doesn't follow herself");
  await ask("follow nobody", 404, ana.call("PUT", "/api/people/nobody/follow")); await ask("unfollow nobody", [404, 200, 204], ana.call("DELETE", "/api/people/nobody/follow"));
  await ask("somebody's posts who isn't there", [404, 200], ana.call("GET", "/api/people/nobody/posts"));
  const was = await ana.json("GET", "/api/people/ben");
  for (let i = 0; i < 3; i++) await ana.call("PUT", "/api/people/ben/follow");
  check((await ana.json("GET", "/api/people/ben")).followers === was.followers, "following somebody three times more counts once", was.followers);
  const both = await Promise.all(Array.from({ length: 20 }, (_, i) => cleo.call(i % 2 ? "PUT" : "DELETE", "/api/people/ben/follow")));
  check(both.every((a) => [200, 204, 503].includes(a.status)), "20 follows and unfollows at once", both.map((a) => a.status).join(" "));
  await cleo.call("DELETE", "/api/people/ben/follow");
  check((await ana.json("GET", "/api/people/ben")).followers === was.followers, "… and the count is right afterwards", `${(await ana.json("GET", "/api/people/ben")).followers} of ${was.followers}`);
  for (const p of ["/api/posts/x", `/api/posts/${randomUUID()}`, "/api/posts/..%2f..%2finternal", `/api/posts/${randomUUID()}/copies`, "/api/drafts/x/steps", "/api/nothing"]) await ask(p.slice(0, 24), [400, 404, 200], ana.call("GET", p));

  // ── An upload address ──
  const film = await video("ind-two-parts", 20, 9, { size: "1920x1080", crf: 8 });
  console.log(`      a film of ${film.bytes} bytes`);
  const parts = Math.ceil(film.bytes / PART);
  const big = (await announce(ben, film, scene.caption("addresses"))).body.id;
  scene.remember(ben, big);
  const { items } = await ben.json("POST", `/api/drafts/${big}/addresses`, { fingerprint: film.fingerprint, parts: [1, 2] });
  const bytes = readFileSync(film.path);
  const put = async (what: string, ok: number[], url: string, b: Buffer | string, more: any = {}) => {
    const { status } = await raw(url, { method: "PUT", body: b as Buffer, seconds: 60, ...more }).catch((e) => ({ status: `no answer: ${e.message.slice(0, 80)}` }) as any);
    check(ok.includes(status), `${what}: ${ok.join(" or ")}`, status);
  };
  const u1 = items[0].url as string;
  await put("an address for another part", [403], u1.replace("partNumber=1", "partNumber=2"), bytes.subarray(0, PART));
  await put("for another draft", [403], u1.replace(big, randomUUID()), bytes.subarray(0, PART));
  await put("with its time made longer", [403], u1.replace("X-Amz-Expires=3600", "X-Amz-Expires=99999"), bytes.subarray(0, PART));
  await put("without uploadId", [403], u1.replace(/uploadId=[^&]+&?/, ""), bytes.subarray(0, PART));
  await put("for 7 MiB", [413], u1, Buffer.alloc(7 * 1048576));
  await put("copying from elsewhere", [403], u1, "", { headers: { "x-amz-copy-source": `/halfstop/uploads/${big}` } });
  for (const method of ["GET", "DELETE", "POST", "HEAD"]) { const { status } = await raw(u1, { method }); check(status === 403 || status === 405, `${method} with an address: refused`, status); }
  await put("part 1 with too few bytes", [200], u1, bytes.subarray(0, 1000));
  const small = await ben.call("PUT", `/api/drafts/${big}/parts/1`, { etag: '"x"' });
  check(small.status === 409 || small.status === 400, "reporting it with a made-up etag is refused", `${small.status} ${small.body?.code}`);
  await sendParts(ben, big, film, Array.from({ length: parts - 1 }, (_, i) => i + 2));
  const f1 = await ben.call("POST", `/api/drafts/${big}/finish`);
  check(f1.status === 409 && f1.body.code === "parts-missing" && f1.body.missing?.join() === "1", "finish with a part of the wrong size: parts-missing, 1", `${f1.status} ${f1.body.code} ${f1.body.missing}`);
  await sendParts(ben, big, film, [1]);
  await ask("finish", 202, ben.call("POST", `/api/drafts/${big}/finish`));
  await put("the address after finish", [404, 403], u1, bytes.subarray(0, PART));
  await ask("addresses after finish", 409, ben.call("POST", `/api/drafts/${big}/addresses`, { fingerprint: film.fingerprint, parts: [1] }));
  await ask("discard after finish", 409, ben.call("DELETE", `/api/drafts/${big}`));
  const posted = await within(120, "the film is posted", async () => { const d: any = await draftNow(ben, big); return d.status === "posted" && d; }, 500);
  check((await postsOfDraft(big)).length === 1, "one post", posted.postId);

  // ── The originals, work files, odd edge paths ──
  const names = await files(`media/${big}/`);
  check(names.some((n) => n.endsWith("master.m3u8")), "published", names.length);
  const plain = (port: number, line: string) => new Promise<string>((ok) => {
    const s = connect(port, "127.0.0.1", () => s.write(`${line} HTTP/1.1\r\nHost: localhost:${port}\r\nConnection: close\r\n\r\n`));
    let t = ""; s.on("data", (d) => (t += d)).on("close", () => ok(t.slice(9, 12))).on("error", () => ok("closed"));
  });
  for (const p of [`/uploads/${big}`, `/media/../uploads/${big}`, `/media/%2e%2e/uploads/${big}`, `/media/${big}/../../uploads/${big}`, `/media/${big}/%2e%2e/%2e%2e/uploads/${big}`, `/media/${big}/..%2f..%2fuploads%2f${big}`, `/work/${big}/`, `/media/${big}/`, `/media/?list-type=2&prefix=uploads/`,
    `//uploads/${big}`, `/halfstop/uploads/${big}`, `/media/${big}/master.m3u8/../../../uploads/${big}`, `/media/${big.toUpperCase()}/master.m3u8`]) {
    const s = await plain(31140, `GET ${p}`);
    check(["400", "403", "404"].includes(s), `edge ${p.replaceAll(big, "<id>")}: refused`, s);
  }
  const q = await raw(`${EDGE_URL}/media/${big}/master.m3u8?versionId=x&list-type=2`); check(q.status === 200 && q.body.toString().startsWith("#EXTM3U"), "a query changes nothing at the edge", q.status);
  for (const p of [`/halfstop/uploads/${big}`, `/halfstop/uploads/${big}?uploads`, `/halfstop?list-type=2`, "/"]) for (const m of ["GET", "PUT", "POST"]) { const s = await plain(31123, `${m} ${p}`); check(["400", "403", "404", "405", "411"].includes(s), `door ${m} ${p.replaceAll(big, "<id>")}: refused`, s); }
  check(!(await files(`work/${big}/`)).length, "no work files left");

  // ── Discard in the same moment as finish ──
  for (let round = 1; round <= 12; round++) {
    const d = (await announce(ben, file, scene.caption(`discard or finish ${round}`))).body.id;
    await sendParts(ben, d, file, [1]);
    const [a, b] = await sameMoment([{ as: "ben", method: round % 2 ? "POST" : "DELETE", path: `/api/drafts/${d}${round % 2 ? "/finish" : ""}`, body: {} }, { as: "ben", method: round % 2 ? "DELETE" : "POST", path: `/api/drafts/${d}${round % 2 ? "" : "/finish"}`, body: {} }]);
    const [fin, del] = round % 2 ? [a, b] : [b, a];
    const won = fin.status === 202 ? "finish" : "discard";
    const end = await within(60, "it ends", async () => { const r = await ben.call("GET", `/api/drafts/${d}`); return r.status === 404 ? "404" : r.body.status === "posted" ? "posted" : null; }, 300);
    const n = (await postsOfDraft(d)).length;
    check((won === "finish" && del.status === 409 && end === "posted" && n === 1) || (won === "discard" && del.status === 204 && fin.status === 404 && end === "404" && n === 0), `round ${round}: ${won} won, and only that`, `finish ${fin.status} ${fin.body?.code ?? ""}, discard ${del.status} ${del.body?.code ?? ""}, then ${end}, ${n} posts`);
  }
  // ── Eleven at once ──
  const many = await Promise.all(Array.from({ length: 14 }, (_, i) => announce(cleo, file, scene.caption(`many ${i}`))));
  many.forEach((a) => a.body?.id && scene.remember(cleo, a.body.id));
  console.log(`      14 announcements at once: ${many.map((a) => a.status).sort().join(" ")}`);
  await ask("one more", 409, announce(cleo, file, scene.caption("one more")));
  await ask("the door, no query", 403, raw(`${DOOR_URL}/halfstop/uploads/${big}`, { method: "PUT", body: "x" }));
});
