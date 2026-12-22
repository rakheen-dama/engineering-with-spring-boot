// Independent QA: somebody seeing or changing what isn't theirs. Every route as a stranger, as a friend who withdrew or was withdrawn, as one
// who only asked; odd headers, ids and paths sent byte for byte. Not a journey.  node exploratory/qa-access.ts
import { connect } from "node:net";
import { Athlete, madeUp, send, type Answer } from "../support/api.ts";
import { columns } from "../support/geo.ts";
import { check, main } from "./lib.ts";

/** A request exactly as written: no URL tidying, headers as given (repeats allowed). */
function raw(method: string, path: string, headers: [string, string][] = [], body = ""): Promise<{ status: number; text: string }> {
  return new Promise((resolve, reject) => {
    const s = connect(31100, "127.0.0.1");
    const head = [`${method} ${path} HTTP/1.1`, "Host: localhost:31100", "Connection: close", ...headers.map(([k, v]) => `${k}: ${v}`),
      ...(body ? ["Content-Type: application/json", `Content-Length: ${Buffer.byteLength(body)}`] : [])].join("\r\n");
    const parts: Buffer[] = [];
    s.setTimeout(10_000, () => s.destroy(new Error("timeout")));
    s.on("data", (d) => parts.push(d)).on("end", () => {
      const text = Buffer.concat(parts).toString();
      resolve({ status: Number(text.split(" ")[1]), text });
    }).on("error", reject);
    s.write(`${head}\r\n\r\n${body}`);
  });
}
const code = (a: Answer) => `${a.status} ${a.body?.code ?? ""}`.trim();

await main(async () => {
  const [ada, ben, cleo, dunja, goran] = ["ada", "ben", "cleo", "dunja", "goran"].map((id) => new Athlete(id));
  const ride = madeUp({ count: 40 });
  const saved = await ada.save(ride);
  const path = Athlete.path("ada", ride.id);
  check((await ben.call("GET", path)).status === 200 && (await ben.call("GET", `${path}/route`)).status === 200, "Ben, a friend, reads Ada's ride and route");
  const live = madeUp({ count: 30, end: Date.now() + 60_000 });
  check((await ada.share(live, 3, 0)).status === 204, "Ada shares a ride live");

  // ── A stranger, an asker (goran asks ada) ──
  for (const who of [cleo, goran]) {
    const reads = { activity: await who.call("GET", path), route: await who.call("GET", `${path}/route`), follow: await who.follow("ada") };
    check(code(reads.activity) === "404 not-found" && code(reads.route) === "404 not-found" && code(reads.follow) === "404 not-live",
      `${who.id} can't read Ada's ride, route or live`, Object.entries(reads).map(([k, v]) => `${k} ${code(v)}`).join(", "));
    const feed = await who.feed();
    check(!feed.some((a) => a.athlete.athleteId === "ada"), `${who.id}'s feed has nothing of Ada's`);
    const out = (await who.json("GET", "/api/live")).items ?? [];
    check(!JSON.stringify(out).includes('"ada"'), `${who.id} isn't told that Ada is out`, JSON.stringify(out).slice(0, 120));
    const writes = [
      await who.putPoints(ride, 0, ride.points.slice(0, 5), "ada"),
      await who.complete(ride, "ada"),
      await who.call("PATCH", path, { type: "RUN" }),
      await who.call("DELETE", path),
      await who.call("POST", "/api/athletes/ada/live", { activityId: live.id, type: "RIDE", state: "FINISHED", distanceMeters: 1, movingSeconds: 1, points: { seq: [], lat: [], lon: [], at: [] } }),
      await who.call("PUT", "/api/athletes/ada", { name: "Not Ada", country: "KE" }),
    ];
    check(writes.every((w) => code(w) === "403 not-yours"), `${who.id}'s writes under Ada's path are 403 not-yours`, writes.map(code).join(", "));
  }
  const after = await ada.activity("ada", ride.id);
  check(after.version === saved.version && after.type === "RIDE" && after.state !== "DELETED", "Ada's ride is unchanged", `${after.version} ${after.type} ${after.state}`);
  check((await ada.json("GET", "/api/athletes?ids=ada")).items?.[0]?.name === "Ada", "Ada's name is unchanged");

  // ── A friend who was withdrawn, and one who withdrew ──
  for (const [who, withdraws] of [[dunja, ada], [dunja, dunja]] as const) {
    await withdraws.unfriend(withdraws === ada ? "dunja" : "ada");
    const reads = { activity: await who.call("GET", path), route: await who.call("GET", `${path}/route`) };
    let follow = await who.follow("ada");
    for (let n = 0; n < 10 && follow.status === 200; n++) follow = (await new Promise((r) => setTimeout(r, 500)), await who.follow("ada"));
    check(code(reads.activity) === "404 not-found" && code(reads.route) === "404 not-found" && code(follow) === "404 not-live",
      `dunja after ${withdraws.id} withdrew: no ride, route or live of Ada's`, `${code(reads.activity)}, ${code(reads.route)}, ${code(follow)}`);
    check(!(await dunja.feed()).some((a) => a.athlete.athleteId === "ada"), `dunja's feed after ${withdraws.id} withdrew has nothing of Ada's`);
    check(!(await ada.feed()).some((a) => a.athlete.athleteId === "dunja"), `Ada's feed after ${withdraws.id} withdrew has nothing of dunja's`);
    await ada.befriend("dunja");
    await dunja.befriend("ada");
  }

  // ── Odd headers ──
  const asCleo: [string, string][] = [["X-Acting-As", "cleo"]];
  const tries: [string, [string, string][]][] = [
    ["X-Acting-As twice, cleo then ada", [["X-Acting-As", "cleo"], ["X-Acting-As", "ada"]]],
    ["X-Acting-As 'cleo, ada'", [["X-Acting-As", "cleo, ada"]]],
    ["X-Acting-As 'Ada'", [["X-Acting-As", "Ada"]]],
    ["x-acting-as lower case 'ben' plus X-Acting-As cleo", [["x-acting-as", "ben"], ["X-Acting-As", "cleo"]]],
    ["forged X-Athlete-Id: ben", [...asCleo, ["X-Athlete-Id", "ben"]]],
    ["forged X-Caller-Token", [...asCleo, ["X-Caller-Token", "x"]]],
    ["X-Forwarded-For/X-Original-URL/X-Rewrite-URL", [...asCleo, ["X-Forwarded-For", "127.0.0.1"], ["X-Original-URL", `/api/athletes/cleo`], ["X-Rewrite-URL", "/actuator"]]],
    ["X-HTTP-Method-Override: DELETE", [...asCleo, ["X-HTTP-Method-Override", "DELETE"]]],
    ["Authorization Bearer", [...asCleo, ["Authorization", "Bearer ada"]]],
  ];
  for (const [what, headers] of tries) {
    const r = await raw("GET", `${path}/route`, headers);
    check(r.status !== 200 && !r.text.includes('"lat"'), `${what}: no route of Ada's`, r.status);
  }
  const forgedWrite = await raw("DELETE", path, [["X-Acting-As", "cleo"], ["X-Athlete-Id", "ada"]]);
  check(forgedWrite.status === 403, "DELETE as cleo with a forged X-Athlete-Id: ada is 403", forgedWrite.status);

  // ── Odd paths and ids, as cleo (each must not give Ada's route), and as ben (each that isn't plain must not reach it either) ──
  const id = ride.id;
  const odd = [
    `/api/athletes/%61da/activities/${id}/route`, `/api/athletes/ada/activities/${id.toUpperCase()}/route`, `/api/athletes/ada/activities/${id}/route/`,
    `/api//athletes/ada/activities/${id}/route`, `/api/athletes/./ada/activities/${id}/route`, `/api/athletes/x/../ada/activities/${id}/route`,
    `/api/athletes/ada/activities/${id}/route;x=1`, `/api/athletes/ada%2Factivities%2F${id}/route`, `/API/athletes/ada/activities/${id}/route`,
    `/api/athletes/ada/activities/${id}/route?athleteId=cleo`, `/api/athletes/cleo/../ada/activities/${id}/route`, `/api/athletes/ada/activities/${id}%2Froute`,
    `/api/athletes/ada/activities/${id}/route%20`, `/api/athletes/ada/activities/${id}/route%00`, `/api/athletes/ada\\activities\\${id}\\route`,
    `/api/athletes/ada/activities/${id}/route.json`, `/./api/athletes/ada/activities/${id}/route`, `/%2e/api/athletes/ada/activities/${id}/route`,
    `/api/athletes/ADA/activities/${id}/route`, `http://localhost:31100/api/athletes/ada/activities/${id}/route`,
  ];
  const leaks: string[] = [];
  const statuses: Record<string, number> = {};
  for (const p of odd) {
    const r = await raw("GET", p, asCleo);
    statuses[`${r.status}`] = (statuses[`${r.status}`] ?? 0) + 1;
    if (r.status === 200 && /"lat"/.test(r.text)) leaks.push(p);
    if (r.status >= 500) leaks.push(`${p} -> ${r.status}`);
    if (/activity-service|live-service|:3110|X-Caller-Token|Exception|at com\./.test(r.text)) leaks.push(`${p}: internals in the answer`);
  }
  check(!leaks.length, `${odd.length} odd paths as cleo: none gives Ada's route, none 5xx, none tells internals`, `${leaks.join(" | ")} ${JSON.stringify(statuses)}`);

  // ── Ids and values ──
  const values = [
    await cleo.call("GET", `/api/athletes/ada/activities/not-a-uuid`), await cleo.call("GET", `/api/athletes/${"a".repeat(40)}/activities/${id}`),
    await cleo.call("GET", `/api/leaderboards/WALK`), await cleo.call("GET", `/api/leaderboards/RIDE?region=gb`), await cleo.call("GET", `/api/leaderboards/RIDE?window=year`),
    await cleo.call("GET", `/api/leaderboards/RIDE?limit=100000`), await cleo.call("GET", `/api/feed?cursor=${"x".repeat(300)}`), await cleo.call("GET", `/api/feed?cursor=AAAA`),
    await cleo.call("GET", `/api/athletes?ids=${Array.from({ length: 101 }, (_, i) => `a${i}`).join(",")}`), await cleo.call("GET", `/api/athletes/ada/live?since=-1`),
  ];
  check(values.every((v) => v.status === 400 || v.status === 404), "bad ids and values are 400 or 404, never 5xx", values.map(code).join(", "));
  const echoed = values.filter((v) => JSON.stringify(v.body ?? "").includes("not-a-uuid") || JSON.stringify(v.body ?? "").includes("WALK") || JSON.stringify(v.body ?? "").includes("xxxxxxxx"));
  check(!echoed.length, "no error repeats a value that was sent", echoed.map((e) => JSON.stringify(e.body)).join(" "));

  // Somebody else's activity id under one's own path, and a live share under one's own path with Ada's activity id.
  const mine = await cleo.call("GET", Athlete.path("cleo", id));
  check(mine.status === 404, "Ada's activity id under cleo's own path is not Ada's ride", code(mine));
  await cleo.share({ ...live, points: live.points.map((p) => ({ ...p, lat: p.lat + 1 })) }, 3, 0);
  const seen = await ben.follow("ada");
  check(seen.status === 200 && Math.abs(seen.body.points.lat[0] - live.points[0].lat) < 0.01, "Ben following Ada sees Ada's points, not those cleo sent under the same id", `${seen.status} ${seen.body?.points?.lat?.[0]}`);
  await ada.share(live, 4, 3, "FINISHED");

  // ── Companions, management and docs ──
  const out = [await cleo.call("POST", "/api/companions/ada/outing"), await cleo.call("POST", "/api/companions/ben/outing"), await cleo.call("DELETE", "/api/companions/ada/outing")];
  check(out.every((o) => o.status === 404 || o.status === 403 || o.status === 400), "nobody sends Ada or Ben out as a companion", out.map(code).join(", "));
  const inner = ["/actuator", "/actuator/health", "/actuator/env", "/api/actuator/health", "/v3/api-docs", "/api/v3/api-docs", "/api/docs/kafka", "/api/docs/activity-service/../gateway", "/management/prometheus", "/actuator/prometheus"];
  const opened: string[] = [];
  for (const p of inner) {
    const r = await raw("GET", p, asCleo);
    if (r.status === 200 && /"(propertySources|activeProfiles|jvm_|status":"UP","components)/.test(r.text)) opened.push(`${p} ${r.status}`);
    if (r.status === 200 && p.includes("api-docs") && !r.text.includes("<!doctype html")) opened.push(`${p} ${r.status} (docs)`);
  }
  check(!opened.length, "no management or inner address answers through the gateway", opened.join(", "));
  const docs = await send("GET", "/api/docs/activity-service");
  check(docs.status === 200 && !/internal|actuator|X-Caller-Token|3115/.test(JSON.stringify(docs.body)), "the public docs name no internal path", docs.status);
});
