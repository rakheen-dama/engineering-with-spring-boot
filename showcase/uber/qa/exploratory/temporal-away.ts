// Temporal is killed: an open offer can still be accepted, a new request is closed after its minute, and nobody is asked for it later. Not a journey.
//   node exploratory/temporal-away.ts
import { area, away } from "../support/geo.ts";
import { kill, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { named, within } from "../support/wait.ts";
import { everyServiceIsReady } from "../support/api.ts";
import { attempt, check, main, since } from "./lib.ts";

const here = area("J3");
await main("J3", async (scene) => {
  const { ada, ben, cas } = scene;
  const dee = await scene.phone("dee", away(here, 300), "nothing");
  const adas = await requests(ada, here);
  const offer = await within(30, "Dee has Ada's offer", () => dee.seen.get(adas.id), 100);
  await kill("temporal");
  let bens;
  try {
    const yes = await dee.person.answer(offer, "ACCEPT");
    check(yes.status === 200, "the offer that was open can be accepted", yes.status);
    check((await ada.ride(adas.id)).status === "MATCHED", "Ada has her ride");
    for (const step of ["pickup", "complete"]) check((await dee.person.call("POST", `/api/rides/${adas.id}/${step}`)).status === 200, `and it goes on: ${step}`);
    dee.says = "ACCEPT";
    bens = await requests(ben, here);
    const how = await attempt("Ben is told within 65 s", () => settled(ben, bens!.id, bens!.at + 65_000));
    check(how?.status === "NO_DRIVERS", "that nobody was found", `${how?.status} after ${since(bens.at)}`);
  } finally {
    await start("temporal");
  }
  const back = Date.now();
  await attempt("every service is ready again", () => within(90, "ready", everyServiceIsReady));
  console.log(`      ${since(back)} after Temporal's start`);
  await named(Date.now() + 15_000); // as long as J5.3
  check((await scene.offers(bens.id)).length === 0, "nobody was offered Ben's old ride");
  const next = await requests(cas, here);
  check((await settled(cas, next.id, next.at + 65_000)).status === "MATCHED", "a new search finds Dee", since(next.at));
}, ["temporal"]);
