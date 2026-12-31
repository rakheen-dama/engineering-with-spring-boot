// Independent QA: who rests must have been asked. The push provider hangs (its container is frozen), so an offer is written down and not pushed;
// matching-service dies in that moment and comes back after the ride's minute. Does the driver, who never heard of it, rest? Not a journey.
//   node exploratory/qa-unpushed.ts [seconds away=65] [times=2]
import { Person } from "../support/api.ts";
import { area, away } from "../support/geo.ts";
import { container, docker, kill, rests, sql, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, main } from "./lib.ts";

const [seconds, times] = [Number(process.argv[2] ?? 65), Number(process.argv[3] ?? 2)];
const here = area("J7");
await main("J7", async (scene) => {
  const { ada, ben } = scene;
  for (let time = 1; time <= times; time++) {
    // Pings only: whether she could have seen the offer is asked of the push provider's side, not of her looks.
    const id = time % 2 ? "eli" : "finn";
    const eli = await scene.phone(id, away(here, 200), "nothing");
    const price = await ada.fare(here, away(here, 5000, 45));
    let killed = 0;
    let offer = "";
    let adas = { rideId: "" };
    try {
      await docker(["pause", container("city")]);
      adas = await ada.request(price);
      offer = await within(30, "an offer is written down", async () => (await scene.offers(adas.rideId))[0]?.id, 50);
      await kill("matching-service");
      killed = Date.now();
      const [row] = await sql("SELECT outcome, expires_at - clock_timestamp() FROM offers WHERE id = :'o'::uuid", { o: offer });
      console.log(`      killed with the offer open: ${JSON.stringify(row)}`);
    } finally {
      await docker(["unpause", container("city")]);
    }
    await named(killed + seconds * 1000);
    await start("matching-service");
    await attempt("her search is over", () => settled(ada, adas.rideId, Date.now() + 30_000));
    await named(Date.now() + 15_000);
    const pushes = await scene.offers(adas.rideId);
    const now = await new Person(id).now();
    check(!(await rests(id)) && !now.restingUntil, `${id}, to whom no push ever went, doesn't rest`, `offer ${offer.slice(0, 8)}: ${pushes[0].outcome}; restingUntil ${now.restingUntil}, server time ${now.serverTime}`);
    const bens = await requests(ben, here);
    const how = await settled(ben, bens.id, bens.at + 65_000);
    check((await scene.offers(bens.id)).length > 0, "and is asked for the next rider", `${how.status}, ${(await scene.offers(bens.id)).length} offers`);
    await eli.offDuty();
  }
}, ["matching-service"]);
