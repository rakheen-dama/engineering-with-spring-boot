// Temporal, Postgres and ride-service come back at other addresses, as after a move to another machine: how long until a search reaches a
// driver again? Not a journey.
//   node exploratory/new-address.ts [temporal,postgres,ride-service]
// 15 s at most: a start of 5 to 8 s, 1 s until the name is looked up again and as much until somebody tries, and an offer's way of 3 s.
// A container that is started takes the lowest free address, so while each is down small ones take all of them up to its own.
import { area, away } from "../support/geo.ts";
import { container, docker, kill, REDIS, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { everyServiceIsReady } from "../support/api.ts";
import { within } from "../support/wait.ts";
import { check, main, since } from "./lib.ts";

const LIMIT = 15;
const here = area("J3");
const services = (process.argv[2] ?? "temporal,postgres,ride-service").split(",");
const addresses = async (name: string) => JSON.parse(await docker(["inspect", "-f", "{{json .NetworkSettings.Networks}}", name])) as Record<string, { IPAddress: string }>;
const image = (await docker(["inspect", "-f", "{{.Config.Image}}", container(REDIS[0])])).trim();

await main("J3", async (scene) => {
  const dee = await scene.phone("dee", away(here, 300), "ACCEPT");
  for (const service of services) {
    const before = await addresses(container(service));
    const [network] = Object.keys(before);
    const takers: string[] = [];
    await kill(service);
    try {
      for (let taken = ""; taken !== before[network].IPAddress && takers.length < 10; ) {
        takers.push(container(`${service}-place`, takers.length + 1));
        await docker(["run", "-d", "--rm", "--name", takers.at(-1)!, "--memory", "32m", "--cpus", "0.1", "--network", network, image]);
        taken = (await addresses(takers.at(-1)!))[network].IPAddress;
      }
      await start(service);
      const back = Date.now();
      check((await addresses(container(service)))[network].IPAddress !== before[network].IPAddress, `setup: ${service} has another address`);
      await within(120, "every service is ready", everyServiceIsReady);
      const ready = since(back);
      const ride = await requests(scene.ada, here);
      await within(62, "Dee is asked", async () => (await scene.offers(ride.id)).length > 0, 100);
      const took = Date.now() - back;
      check(took <= LIMIT * 1000, `${service}: a search reaches a driver within ${LIMIT} s of its start`, `${(took / 1000).toFixed(1)} s, ready after ${ready}`);
      await settled(scene.ada, ride.id, Date.now() + 10_000);
      for (const step of ["pickup", "complete"]) await dee.person.call("POST", `/api/rides/${ride.id}/${step}`);
    } finally {
      await docker(["stop", "-t", "1", ...takers]);
    }
  }
}, services);
