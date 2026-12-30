// One of the three Redis servers is killed for 15 s. What needs it says so and waits; the rest goes on. Not a journey.
//   node exploratory/one-redis-away.ts
// By contracts/vectors/regions.json: J1's own region, Dee and Finn are on shard 1; J7's region and Eli on shard 2, which is redis-3.
import { area, away } from "../support/geo.ts";
import { kill, REDIS, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { named } from "../support/wait.ts";
import { health } from "../support/api.ts";
import { attempt, check, main, since } from "./lib.ts";

const [there, gone] = [area("J1"), area("J7")];
await main("J1", async (scene) => {
  const { ada, ben } = scene;
  check(there.asked3km.every((r) => r.shard === 1) && gone.shard === 2, "setup: the two places are on different servers");
  const [dee, eli, finn] = [await scene.phone("dee", away(there, 300), "ACCEPT"), await scene.phone("eli", away(there, 6000), "nothing"), await scene.phone("finn", away(gone, 300), "ACCEPT")];
  await kill(REDIS[2]);
  const killed = Date.now();
  let bens;
  try {
    bens = await requests(ben, gone);
    const adas = await requests(ada, there);
    const how = await attempt("a search that doesn't need it goes on", () => settled(ada, adas.id, adas.at + 60_000));
    check(how?.status === "MATCHED", "Ada is matched with Dee", `${how?.status} after ${since(adas.at)}`);
    await named(Math.max(Date.now(), killed + 15_000));
    check(dee.taken(killed) >= 2, "Dee's pings are taken", dee.taken(killed));
    for (const [who, phone] of [["Eli's (his own server)", eli], ["Finn's (his region's server)", finn]] as const) {
      const refused = phone.pings.filter((p) => p.at > killed + 1000);
      check(refused.length > 0 && refused.every((p) => p.status === 503 && ["positions-unavailable", "busy"].includes(p.code!)), `${who} pings say 503 positions-unavailable`, [...new Set(refused.map((p) => `${p.status} ${p.code ?? ""}`))].join(", "));
    }
    check((await ben.ride(bens.id)).status === "MATCHING", "\"can't say\" isn't \"nobody\": Ben's search waits");
    check((await health()).services["location-service"] === "DOWN", "location-service says that it isn't ready");
  } finally {
    await start(REDIS[2]);
  }
  const back = Date.now();
  const how = await attempt("Ben's search is over within his minute", () => settled(ben, bens.id, bens.at + 60_000));
  check(how?.status === "MATCHED", "Ben is matched with Finn", `${how?.status}, ${since(back)} after the server's start`);
}, [REDIS[2]]);
