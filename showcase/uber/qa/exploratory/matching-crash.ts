// matching-service crashes and is started again at once: how long does a request that is made at that moment wait (gap 15)? Not a journey.
//   node exploratory/matching-crash.ts [times=2]
// By ACCEPTANCE.md's last line 13 s at most: Kafka holds the dead instance's partitions for a session of 10 s, and an offer's way is 3 s. Judged by
// the database's clock.
import { area, away, destinationOf } from "../support/geo.ts";
import { kill, ridesSince, start } from "../support/infra.ts";
import { everyServiceIsReady } from "../support/api.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";

const here = area("J5");
const LIMIT = 13;
await main("J5", async (scene) => {
  const { ada, offers } = scene;
  await scene.phone("dee", away(here, 300), "DECLINE"); // so she is free again for the next time
  for (let time = 1; time <= Number(process.argv[2] ?? 2); time++) {
    const fare = await ada.fare(here, destinationOf(here));
    await kill("matching-service");
    const [{ rideId }] = await Promise.all([ada.request(fare), start("matching-service")]);
    // Waited for as long as the search lasts, so that a failure says how long it took.
    const offer = await within(62, "Dee is asked before the ride's minute is over", async () => (await offers(rideId))[0], 500);
    const ride = (await ridesSince(scene.began)).find((r) => r.id === rideId)!;
    const took = (offer.offeredAt - ride.requestedAt) / 1000;
    check(took <= LIMIT, `time ${time}: a request at the moment of the crash reaches a driver within ${LIMIT} s`, `${took.toFixed(1)} s`);
    await ada.cancel(rideId, "MATCHING");
    await within(90, "every service is ready", everyServiceIsReady);
  }
}, ["matching-service"]);
