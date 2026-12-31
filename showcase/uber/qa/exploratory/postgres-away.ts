// Postgres is killed for 20 s, with a ride under way and a search open: what people are told, and what is still there afterwards. Not a journey.
//   node exploratory/postgres-away.ts
import { area, away } from "../support/geo.ts";
import { kill, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, main, since } from "./lib.ts";

const here = area("J1");
await main("J1", async (scene) => {
  const { ada, ben, cas, gwen } = scene;
  const dee = await scene.phone("dee", away(here, 300), "ACCEPT");
  const adas = await requests(ada, here);
  check((await settled(ada, adas.id, adas.at + 60_000)).status === "MATCHED", "Ada has a ride with Dee");
  await scene.phone("eli", away(here, 200, 90), "nothing");
  const bens = await requests(ben, here);
  await within(30, "Eli has Ben's offer", async () => (await scene.offers(bens.id)).length === 1);

  await kill("postgres");
  const killed = Date.now();
  const told = async (what: string, fn: () => Promise<{ status: number; body: any }>) => {
    const asked = Date.now();
    const a = await fn().catch((e) => ({ status: 0, body: { code: e.message } }));
    check(a.status === 503 && ["database-unavailable", "busy"].includes(a.body?.code), `${what}: 503 database-unavailable`, `${a.status} ${a.body?.code} after ${since(asked)}`);
  };
  try {
    await Promise.all([
      told("Ada's ride", () => ada.call("GET", `/api/rides/${adas.id}`)),
      told("a price", () => cas.call("POST", "/api/fares", { pickup: { lat: here.lat, lng: here.lng }, destination: away(here, 5000) })),
      told("picking up", () => dee.person.call("POST", `/api/rides/${adas.id}/pickup`)),
      told("cancelling", () => ben.cancel(bens.id, "MATCHING")),
    ]);
    await named(killed + 20_000);
    check(dee.taken(killed) >= 3, "pings go on without Postgres", `${dee.taken(killed)} taken in 20 s`);
    check((await gwen.call("GET", `/api/dispatch/drivers?lat=${here.lat}&lng=${here.lng}`)).status === 200, "the dispatcher's map goes on");
  } finally {
    await start("postgres");
  }
  const back = Date.now();
  await attempt("rides are back", () => within(60, "Ada's ride", async () => (await ada.ride(adas.id)).status === "MATCHED"));
  console.log(`      ${since(back)} after Postgres' start`);
  const how = await attempt("Ben's search is over by the end of its minute", () => settled(ben, bens.id, Math.max(bens.at + 65_000, back + 30_000)));
  console.log(`      ${how?.status}, ${since(bens.at)} after his request`);
  for (const step of ["pickup", "complete"]) check((await dee.person.call("POST", `/api/rides/${adas.id}/${step}`)).status === 200, `Ada's ride goes on: ${step}`);
  const next = await requests(cas, here);
  check((await settled(cas, next.id, next.at + 65_000)).status === "MATCHED", "and a new search finds Dee (Temporal is back, too)", since(next.at));
}, ["postgres"]);
