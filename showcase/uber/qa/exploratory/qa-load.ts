// Independent QA: 200 of the city's drivers on duty and 200 riders at once, again and again for so many minutes, if wanted with parts dying on
// the way. Not a journey.   node exploratory/qa-load.ts [minutes=10] [what dies, by +, one after the other: postgres,ride-service+redis-1+temporal] [seconds away=10]
import { area } from "../support/geo.ts";
import { databaseNow, docker, kill, offersSince, ridesSince, start } from "../support/infra.ts";
import { send, type City } from "../support/api.ts";
import { cityGoesHome } from "../support/road.ts";
import { within } from "../support/wait.ts";
import { attempt, check, main } from "./lib.ts";
import { audit, handedOver } from "./qa-audit.ts";

const minutes = Number(process.argv[2] ?? 10);
const outages = (process.argv[3] ?? "").split("+").filter(Boolean).map((o) => o.split(","));
const away = Number(process.argv[4] ?? 10);
const { lat, lng } = area("J8");
const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms));
const part = (all: number[], p: number) => (all.length ? Math.round(all.toSorted((a, b) => a - b)[Math.min(all.length - 1, Math.ceil(p * all.length) - 1)]) : null);

await main("J8", async ({ gwen, ada }) => {
  await gwen.json("POST", "/api/city/drivers", { count: 200, around: { lat, lng }, radiusMetres: 2000, silentPercent: 10, rideSeconds: 5 });
  await within(90, "all the drivers are on duty", async () => (await gwen.city()).drivers.onDuty === 200, 500);
  const began = Date.now();
  let on = true;
  // Somebody who just looks, once a second, on a connection of their own.
  const looks: { at: number; ms: number; status: number; code: string }[] = [];
  const looking = (async () => {
    while (on) {
      const at = Date.now();
      const a = await ada.call("GET", "/api/rides/current", undefined, { seconds: 8 }).catch((e) => ({ status: 0, body: { code: e.message } }));
      looks.push({ at, ms: Date.now() - at, status: a.status, code: a.body?.code ?? "" });
      await sleep(Math.max(0, 1000 - (Date.now() - at)));
    }
  })();
  const memory: Record<string, number> = {};
  const weighing = (async () => {
    while (on) {
      for (const line of (await docker(["stats", "--no-stream", "--format", "{{.Name}} {{.MemUsage}} {{.MemPerc}}"]).catch(() => "")).split("\n")) {
        const [name, used, , , percent] = line.split(" ");
        if (name?.startsWith("showcase-uber")) memory[name] = Math.max(memory[name] ?? 0, Number.parseFloat(percent ?? "0"));
        void used;
      }
      await sleep(8000);
    }
  })();
  const dying = (async () => {
    for (const [i, parts] of outages.entries()) {
      await sleep(Math.max(0, began + ((i + 1) * minutes * 60_000) / (outages.length + 1) - Date.now()));
      console.log(`      ${((Date.now() - began) / 1000).toFixed(0)} s: ${parts.join(" and ")} die for ${away} s`);
      await Promise.all(parts.map((p) => kill(p)));
      await sleep(away * 1000);
      await Promise.all(parts.map((p) => start(p)));
    }
  })();
  const rounds: object[] = [];
  while (Date.now() - began < minutes * 60_000) {
    // Who is still on a ride can't ask for another.
    await within(60, "every ride is over", async () => (await gwen.city()).drivers.onRide === 0, 500).catch((e) => check(false, "every ride is over", e.message));
    const asked = Date.now();
    const said = await send({ as: "gwen", method: "POST", path: "/api/city/concert", body: { riders: 200, at: { lat, lng } }, seconds: 8 }).catch(() => null);
    if (!said || said.status >= 400) { await sleep(1000); continue; }
    const concert = await within(150, "every rider has heard how it ended", async () => {
      const { concert } = (await gwen.city()) as City;
      return concert?.settledAt && Date.parse(concert.settledAt) > asked - 2000 ? concert : null;
    }, 500).catch((e) => (check(false, "the concert ends", e.message), null));
    if (!concert) break;
    rounds.push({ "from s": Math.round((asked - began) / 1000), riders: concert.riders, matched: concert.matched, nobody: concert.nobody, failed: concert.failed, "settled after s": concert.startedAt ? Math.round((Date.parse(concert.settledAt!) - Date.parse(concert.startedAt)) / 100) / 10 : null });
  }
  await dying;
  on = false;
  await Promise.all([looking, weighing]);
  console.table(rounds);
  const took = looks.filter((l) => l.status === 200).map((l) => l.ms);
  const bad = Object.entries(Object.groupBy(looks.filter((l) => l.status !== 200), (l) => `${l.status} ${l.code}`)).map(([k, all]) => `${all!.length} x ${k}`).join(", ");
  console.log(`      a look: ${looks.length} times, p50 ${part(took, 0.5)} ms, p95 ${part(took, 0.95)} ms, p99 ${part(took, 0.99)} ms, longest ${part(took, 1)} ms; not answered: ${bad || "none"}`);
  console.log(`      highest memory, % of the limit: ${Object.entries(memory).map(([n, m]) => `${n.slice(14, -2)} ${m}`).join(", ")}`);
  if (!outages.length) check(!bad, "without an outage every look is answered", bad);
  await cityGoesHome(gwen);
  const since = (await databaseNow()) - (Date.now() - began) - 5000;
  const [offers, rides] = [await offersSince(since), await ridesSince(since)];
  const wait = rides.filter((r) => r.matchedAt !== null).map((r) => (r.matchedAt! - r.requestedAt) / 1000);
  console.log(`      ${rides.length} rides (${Object.entries(Object.groupBy(rides, (r) => r.status)).map(([s, all]) => `${all!.length} ${s}`).join(", ")}), ${offers.length} offers; matched after p50 ${wait.length ? part(wait, 0.5) : "-"} s, p95 ${part(wait, 0.95)} s, last ${part(wait, 1)} s`);
  await attempt("the tables are right", async () => {
    const wrong = [...await audit(since), ...await handedOver()];
    if (wrong.length) throw new Error(`${wrong.length}: ${wrong.slice(0, 8).join("; ")}`);
  });
}, [...new Set(outages.flat())]);
