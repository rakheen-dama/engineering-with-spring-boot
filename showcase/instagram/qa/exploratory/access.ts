// Somebody seeing or changing what isn't theirs: forged headers, somebody else's draft, inner addresses, the original of a photo, the upload door without a
// signature. Not a journey.
//   node exploratory/access.ts
import { send } from "../support/api.ts";
import { DOOR_URL, EDGE_URL } from "../support/env.ts";
import { photo } from "../support/files.ts";
import { announce, draftNow, wholeFeed } from "../support/posting.ts";
import { raw } from "../support/raw.ts";
import { check, main } from "./lib.ts";

const file = await photo("access", { seed: 141 });
/** Nothing of the inside comes back. */
const INSIDE = /(post|follow|processing)-service:|feed-(api|worker):|dynamodb:|rustfs|org\.springframework|software\.amazon|java\.|Exception|\bat com\./;

await main({ ana: ["ben"] }, async (scene) => {
  const { ana, ben } = scene.people;
  const mine = await announce(ben, file, scene.caption("Ben's own"));
  const draft = mine.body.id as string;
  scene.remember(ben, draft);
  const print = { fingerprint: file.fingerprint, parts: [1] };
  const says = async (what: string, status: number, code: string | null, ask: ReturnType<typeof send>) => {
    const a = await ask;
    check(a.status === status && (code === null || a.body?.code === code), `${what}: ${status} ${code ?? ""}`, `${a.status} ${a.body?.code ?? ""}`);
    if (INSIDE.test(JSON.stringify(a.body))) check(false, `${what}: the answer tells about the inside`, JSON.stringify(a.body).slice(0, 200));
  };

  // ── Who is calling ──
  for (const [what, headers] of Object.entries({ nobody: {}, "X-User-Id alone": { "X-User-Id": "ben" }, "a made-up caller token": { "X-User-Id": "ben", "X-Caller-Token": "x".repeat(40) } }))
    await says(`my drafts, with ${what}`, 401, "not-signed-in", send({ method: "GET", path: "/api/drafts", headers: headers as Record<string, string> }));
  for (const who of ["mallory", "fan-01"]) await says(`my drafts as ${who}`, 401, "person-unknown", send({ as: who, method: "GET", path: "/api/drafts" }));
  for (const who of ["BEN", "ben,ana", "../ben"]) await says(`as ${who}`, 401, "not-signed-in", send({ as: who, method: "GET", path: "/api/drafts" }));
  const forged = { headers: { "X-User-Id": "ben" } };
  check((await ana.call("GET", "/api/drafts", undefined, forged)).body.items.every((d: { id: string }) => d.id !== draft), "Ana with a forged X-User-Id sees her own drafts, not Ben's");

  // ── Ben's draft, as Ana, forged or not; and as Ben, so that it can be seen that it is there ──
  const ways: [string, string, unknown?][] = [["GET", ""], ["GET", "/upload"], ["POST", "/addresses", print], ["PUT", "/parts/1", { etag: '"x"' }], ["POST", "/finish"], ["GET", "/steps"], ["DELETE", ""]];
  for (const [method, path, body] of ways) for (const [how, more] of [["", {}], [" with a forged X-User-Id", forged]] as const)
    await says(`Ana: ${method} Ben's draft${path}${how}`, 404, "not-found", ana.call(method, `/api/drafts/${draft}${path}`, body, more));
  check((await draftNow(ben, draft)).status === "uploading" && (await ben.call("POST", `/api/drafts/${draft}/addresses`, print)).status === 200, "Ben still has it, untouched");

  // ── What is never routed ──
  for (const path of ["/internal/drafts/waiting", `/internal/drafts/${draft}/start`, "/api/internal/people", "/storage-events", "/actuator/health", "/api/actuator/prometheus"]) {
    const a = await send({ as: "ben", method: path.endsWith("start") ? "POST" : "GET", path }).catch((e) => ({ status: 0, body: String(e.message) })); // the page's own HTML is no JSON
    check(a.status === 404 || a.status === 405 || a.status === 400 || /no JSON: <!doctype/i.test(String(a.body)), `${path} leads to no service`, a.status || "the page");
  }
  for (const path of ["/api/drafts/../../internal/drafts/waiting", "/api/drafts/%2e%2e/%2e%2e/internal/drafts/waiting", "/api/drafts;x=1", "/api//drafts"]) {
    // URL would tidy these up, so they are asked for as they are.
    const { connect } = await import("node:net");
    const { direct, BASE_URL } = await import("../support/env.ts");
    const { to, host } = direct(BASE_URL);
    const status = await new Promise<number>((ok, no) => {
      const s = connect(Number(to.port || 80), "127.0.0.1", () => s.write(`GET ${path} HTTP/1.1\r\nHost: ${host}\r\nX-Acting-As: ben\r\nConnection: close\r\n\r\n`));
      s.once("data", (d) => (ok(Number(String(d).split(" ")[1])), s.destroy())).on("error", no);
    });
    if (path.includes("//")) check(status === 400 || status === 404, `${path}: refused`, status);
    else check(status === 400, `${path}: 400 before any routing`, status);
  }

  // ── The original, and the door ──
  const sent = await scene.sends("ben", file, "posted");
  const id = await scene.posted("ben", sent.draft, 60);
  check((await raw((await ben.json("GET", `/api/posts/${id}`)).pictures[0].webpUrl)).status === 200, "a published file is there for everybody");
  for (const [what, address, method] of [
    ["the original at the edge", `${EDGE_URL}/media/../uploads/${sent.draft}`, "GET"], ["the original by its name", `${EDGE_URL}/uploads/${sent.draft}`, "GET"], ["the bucket at the edge", `${EDGE_URL}/halfstop/uploads/${sent.draft}`, "GET"],
    ["the original at the door", `${DOOR_URL}/halfstop/uploads/${sent.draft}`, "GET"], ["the door without a signature", `${DOOR_URL}/halfstop/uploads/${draft}?partNumber=1`, "PUT"],
    ["the door's bucket", `${DOOR_URL}/halfstop/?list-type=2`, "GET"], ["deleting at the edge", `${EDGE_URL}/media/${sent.draft}/320.webp`, "DELETE"],
  ]) {
    const { status } = await raw(address, { method });
    check([403, 404, 405].includes(status), `${what}: refused`, status);
  }
  const everything = JSON.stringify([await wholeFeed(ana), await ana.json("GET", `/api/posts/${id}`), await ana.json("GET", "/api/people/ben/posts")]);
  check(!/uploads\/|X-Amz-|[Ss]ignature/.test(everything), "no answer to Ana holds the address of an original or a permission");
  await ben.call("DELETE", `/api/drafts/${draft}`);
});
