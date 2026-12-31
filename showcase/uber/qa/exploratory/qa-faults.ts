// Independent QA: two parts die at an unlucky moment. Not a journey.
//   node exploratory/qa-faults.ts offer|answer|ride <a,b> [seconds away=8] [times=2]
// offer:  Eli (silent) has Ada's offer when they die; Dee, further away, says yes.
// answer: Dee's yes is on its way when they die (0 to 60 ms after it was sent); her phone asks again as contracts/phone.md says.
// ride:   Ada has been picked up when they die; Dee finishes meanwhile, and asks again until it is heard.
import { setTimeout as sleep } from "node:timers/promises";
import { everyServiceIsReady, Person, type Answer } from "../support/api.ts";
import { area, away } from "../support/geo.ts";
import { kill, start } from "../support/infra.ts";
import { requests, settled } from "../support/road.ts";
import { named, within } from "../support/wait.ts";
import { attempt, check, main, since } from "./lib.ts";
import { audit, handedOver } from "./qa-audit.ts";

const [moment, pair, seconds = "8", times = "2"] = process.argv.slice(2);
const parts = pair.split(",");
const here = area("J5");
const code = (a: Answer) => `${a.status}${a.body?.code ? ` ${a.body.code}` : ""}`;

/** Asks until it is answered with anything but "later"; every answer on the way. */
async function insist(fn: () => Promise<Answer>, until: number): Promise<{ last: Answer; heard: string[] }> {
  const heard: string[] = [];
  for (;;) {
    const last = await fn().catch((e) => ({ status: 0, body: null, error: (e as Error).message }) as unknown as Answer);
    heard.push(code(last));
    if (![0, 408, 429, 502, 503, 504].includes(last.status) || Date.now() > until) return { last, heard };
    await sleep(500);
  }
}
const kinds = (heard: string[]) => Object.entries(Object.groupBy(heard, (h) => h)).map(([k, all]) => `${all!.length} x ${k}`).join(", ");
async function outage(meanwhile: () => Promise<void> = async () => {}) {
  await Promise.all(parts.map((p) => kill(p)));
  const killed = Date.now();
  const doing = meanwhile();
  await named(killed + Number(seconds) * 1000);
  await Promise.all(parts.map((p) => start(p)));
  const back = Date.now();
  await doing;
  return back;
}

await main("J5", async (scene) => {
  const { ada, ben } = scene;
  const dees = away(here, 300);
  for (let time = 1; time <= Number(times); time++) {
    console.log(`── ${moment}, ${parts.join(" and ")} away for ${seconds} s, time ${time}`);
    if (moment === "offer") {
      if (time === 1) await scene.phone("dee", dees, "ACCEPT");
      const eli = await scene.phone(time % 2 ? "eli" : "finn", away(here, 100, 90), "nothing");
      const adas = await requests(ada, here);
      await within(30, "Eli has the offer", async () => (await scene.offers(adas.id)).length === 1, 100);
      const back = await outage();
      const how = await attempt("Ada's search is over within her minute, or 25 s after they are back", () => settled(ada, adas.id, Math.max(adas.at + 65_000, back + 25_000)));
      console.log(`      ${how?.status}, ${since(adas.at)} after her request, ${since(back)} after their start`);
      if (how?.status === "MATCHED") for (const step of ["pickup", "complete"]) check((await insist(() => new Person("dee").call("POST", `/api/rides/${adas.id}/${step}`), Date.now() + 10_000)).last.status === 200, step);
      await eli.offDuty();
    }
    if (moment === "answer") {
      if (time === 1) await scene.phone("dee", dees, "nothing");
      const adas = await requests(ada, here);
      const dee = new Person("dee");
      const offer = await within(30, "Dee has the offer", async () => { const { offer } = await dee.now(); return offer?.rideId === adas.id && offer.offerId; }, 100);
      const pressed = Date.now();
      const yes = insist(() => dee.answer(offer, "ACCEPT"), pressed + 60_000);
      await sleep([0, 5, 15, 30, 60][(time - 1) % 5]);
      const back = await outage();
      const { last, heard } = await yes;
      console.log(`      Dee heard ${kinds(heard)}, ${since(back)} after their start`);
      const ride = await attempt("Ada can be told", () => within(40, "her ride", () => ada.ride(adas.id)));
      const row = await within(20, "the row", async () => (await scene.offers(adas.id)).find((o) => o.id === offer));
      const mine = last.status === 200 && last.body.ride?.rideId === adas.id;
      check(mine ? row.outcome === "ACCEPTED" : row.outcome !== "ACCEPTED", "what Dee heard last is what the tables say", `${code(last)}, ${row.outcome}; Ada reads ${ride?.status}`);
      if (mine) for (const step of ["pickup", "complete"]) check((await insist(() => dee.call("POST", `/api/rides/${adas.id}/${step}`), Date.now() + 20_000)).last.status === 200, step);
      else await attempt("Ada's search is over by the end of its minute", () => settled(ada, adas.id, Math.max(adas.at + 65_000, Date.now() + 25_000)));
      const now = await within(20, "how Dee stands", () => dee.now());
      check(!now.ride && !now.restingUntil, "Dee is free and doesn't rest: she said something", JSON.stringify({ ride: now.ride?.status, restingUntil: now.restingUntil }));
    }
    if (moment === "ride") {
      if (time === 1) await scene.phone("dee", dees, "ACCEPT");
      const dee = new Person("dee");
      const adas = await requests(ada, here);
      check((await settled(ada, adas.id, adas.at + 60_000)).status === "MATCHED", "Ada has Dee");
      check((await dee.call("POST", `/api/rides/${adas.id}/pickup`)).status === 200, "picked up");
      let end: { last: Answer; heard: string[] } | undefined;
      const back = await outage(async () => { await sleep(1000); end = await insist(() => dee.call("POST", `/api/rides/${adas.id}/complete`), Date.now() + 60_000); });
      check(end!.last.status === 200, "Dee's finish is heard in the end", `${kinds(end!.heard)}, ${since(back)} after their start`);
      const after = await requests(ben, here).catch(() => within(30, "Ben can request", () => requests(ben, here), 1000));
      const how = await attempt("Ben is matched with Dee within his minute", () => settled(ben, after.id, after.at + 65_000));
      check(how?.status === "MATCHED", "Dee is found again", `${how?.status} ${since(after.at)} after his request`);
      for (const step of ["pickup", "complete"]) await insist(() => dee.call("POST", `/api/rides/${after.id}/${step}`), Date.now() + 10_000);
    }
    await attempt("every service is ready", () => within(90, "ready", everyServiceIsReady, 1000));
    const wrong = [...await audit(scene.began), ...await handedOver()];
    check(!wrong.length, "the tables are right", wrong.slice(0, 5).join("; "));
  }
}, parts);

