// Kafka is killed for 20 s: requests are taken and wait, nobody is told an error, and they are found late or closed after their minute. Not a journey.
//   node exploratory/kafka-away.ts [seconds away=20]
import { area, away } from "../support/geo.ts";
import { kill, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { named } from "../support/wait.ts";
import { attempt, check, main, since } from "./lib.ts";

const here = area("J2");
const seconds = Number(process.argv[2] ?? 20);
await main("J2", async (scene) => {
  const { ada, ben, gwen } = scene;
  const dee = await scene.phone("dee", away(here, 300), "ACCEPT");
  await kill("kafka");
  const killed = Date.now();
  let adas;
  try {
    adas = await requests(ada, here);
    check(true, "Ada's request is taken without Kafka", since(adas.at));
    await named(killed + seconds * 1000);
    check((await ada.ride(adas.id)).status === "MATCHING", "it waits");
    check((await scene.offers(adas.id)).length === 0, "nobody could be asked yet");
    check(dee.taken(killed) >= Math.floor(seconds / 7), "pings go on", `${dee.taken(killed)} taken`);
  } finally {
    await start("kafka");
  }
  const back = Date.now();
  const how = await attempt("Ada's search is over within 65 s of her request", () => settled(ada, adas.id, adas.at + 65_000));
  console.log(`      ${how?.status}, ${since(adas.at)} after her request, ${since(back)} after Kafka's start`);
  if (how?.status === "MATCHED") {
    for (const step of ["pickup", "complete"]) check((await dee.person.call("POST", `/api/rides/${adas.id}/${step}`)).status === 200, `the ride goes on: ${step}`);
    // Who is on a ride travels through Kafka as well.
    await attempt("Dee is on the map again", async () => {
      for (const until = Date.now() + 30_000; ; await named(Date.now() + 500)) {
        if ((await gwen.free(here)).drivers.some((d) => d.driverId === "dee")) return;
        if (Date.now() > until) throw new Error("not within 30 s");
      }
    });
  }
  const next = await requests(ben, here);
  check((await settled(ben, next.id, next.at + 65_000)).status === "MATCHED", "a new search finds Dee", since(next.at));
}, ["kafka"]);
