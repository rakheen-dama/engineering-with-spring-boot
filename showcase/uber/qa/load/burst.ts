// Bursts of riders who request at the same moment, one after the other, and a small table of how they went. Not a journey.
//
//   node load/burst.ts [riders=25,50,100] [drivers=150] [silent %=20] [what to kill 2 s into each burst, or none] [seconds away=0]
//   What to kill: services by commas, a second copy as ride-service:2.
//
// The riders and drivers are the city's, in J8's area. Counts and times are the database's own. Times mean something on a quiet machine only.
import { driverHasTwoOffers, driverHasTwoRides, notSettled, rideHasTwoOffers } from "../support/books.ts";
import { area } from "../support/geo.ts";
import { databaseNow, kill, offersSince, ridesSince, start } from "../support/infra.ts";
import { cityGoesHome } from "../support/road.ts";
import { named, within } from "../support/wait.ts";
import { check, main } from "../exploratory/lib.ts";

const riders = (process.argv[2] ?? "25,50,100").split(",").map(Number);
const [drivers, silentPercent] = [Number(process.argv[3] ?? 150), Number(process.argv[4] ?? 20)];
const victims = (process.argv[5] ?? "none").split(",").filter((v) => v !== "none").map((v) => ({ service: v.split(":")[0], copy: Number(v.split(":")[1] ?? 1) }));
const away = Number(process.argv[6] ?? 0);
const { lat, lng } = area("J8");

/** The value below which this part of them lies, in seconds; of nothing, nothing. */
const at = (all: number[], part: number) => (all.length ? Number((all.toSorted((a, b) => a - b)[Math.min(all.length - 1, Math.ceil(part * all.length) - 1)] / 1000).toFixed(1)) : null);

await main("J8", async ({ gwen }) => {
  const table: Record<string, object> = {};
  for (const [i, count] of riders.entries()) {
    await cityGoesHome(gwen);
    await gwen.json("POST", "/api/city/drivers", { count: drivers, around: { lat, lng }, radiusMetres: 1500, silentPercent });
    await within(60, "all the drivers are on duty", async () => (await gwen.city()).drivers.onDuty === drivers);
    const from = await databaseNow();
    await gwen.json("POST", "/api/city/concert", { riders: count, at: { lat, lng } });
    const began = await within(60, "all request", async () => (await gwen.city()).concert?.startedAt);
    if (victims.length) {
      await named(Date.parse(began) + 2000);
      const killed = Date.now();
      try {
        for (const v of victims) await kill(v.service, v.copy);
        await named(killed + away * 1000);
      } finally {
        for (const v of victims) await start(v.service, v.copy);
      }
    }
    const concert = await within(90, "every rider has heard how it ended", async () => {
      const { concert } = await gwen.city();
      return concert?.settledAt ? concert : null;
    });
    const settled = (Date.parse(concert.settledAt!) - Date.parse(concert.startedAt!)) / 1000;
    await cityGoesHome(gwen); // so that every ride is over: "ever" is all of it
    const [offers, rides] = [await offersSince(from), await ridesSince(from)];
    const first = rides.flatMap((r) => offers.find((o) => o.ride === r.id) ?? []).map((o) => o.offeredAt - rides.find((r) => r.id === o.ride)!.requestedAt);
    const matched = rides.filter((r) => r.matchedAt !== null).map((r) => r.matchedAt! - r.requestedAt);
    table[`${i + 1}: ${count} riders`] = {
      matched: matched.length, nobody: rides.filter((r) => r.status === "NO_DRIVERS").length, failed: concert.failed,
      "first offer p50 s": at(first, 0.5), "matched p50 s": at(matched, 0.5), "p95 s": at(matched, 0.95), "last s": at(matched, 1), "all told after s": Number(settled.toFixed(1)),
      offers: offers.length, "ran out": offers.filter((o) => !o.outcome).length, withdrawn: offers.filter((o) => o.outcome === "WITHDRAWN").length,
    };
    const say = `${count} riders:`;
    check(rides.length === count && concert.failed === 0, `${say} each has one ride`, `${rides.length} rides, ${concert.failed} failed`);
    const late = notSettled(rides, 65);
    check(!late.length && settled <= 65, `${say} settled within 65 s`, late.slice(0, 3).join("; ") || `${settled.toFixed(1)} s`);
    const two = [...driverHasTwoRides(rides), ...driverHasTwoOffers(offers), ...rideHasTwoOffers(offers)];
    check(!two.length, `${say} never two at once`, two.slice(0, 3).join("; "));
  }
  console.log(`${drivers} drivers within 1.5 km, ${silentPercent} % silent${victims.length ? `, killed 2 s into it: ${process.argv[5]}, for ${away} s` : ""}`);
  console.table(table);
}, victims.map((v) => `${v.service}:${v.copy}`));
