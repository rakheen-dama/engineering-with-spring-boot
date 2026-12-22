// Independent QA: a ride lost or doubled. Kills at unlucky moments (right after the last request of a save was sent, right after a correction),
// a ride of 50,000 points and one point more, then the books. Not a journey.  node exploratory/qa-saving.ts [rounds=2]
import { Athlete, madeUp, type Ride } from "../support/api.ts";
import { columns } from "../support/geo.ts";
import { kill, start } from "../support/stack.ts";
import { named, within } from "../support/wait.ts";
import { audit, check, logged, main, since } from "./lib.ts";

const rounds = Number(process.argv[2] ?? 2);

await main(async () => {
  const began = Date.now();
  const ada = new Athlete("ada");
  const rides: { who: Athlete; ride: Ride }[] = [];
  /** Saves like a phone: every request again until it is answered 2xx. */
  const persist = async (ride: Ride, deadline = Date.now() + 90_000) => {
    for (let first = 0; first < ride.points.length; first += 1000) {
      for (;;) {
        const a = await ada.putPoints(ride, first, ride.points.slice(first, first + 1000)).catch(() => ({ status: 0, body: null }));
        if (a.status === 204) break;
        if (Date.now() > deadline) throw new Error(`points from ${first}: ${a.status}`);
        await named(Date.now() + 500);
      }
    }
    for (;;) {
      const a = await ada.complete(ride).catch(() => ({ status: 0, body: null }));
      if (a.status === 200) return a.body;
      if (a.status >= 400 && a.status < 500 && a.body?.code && a.body.code !== "person-unknown") throw new Error(`complete: ${a.status} ${a.body.code}`);
      if (Date.now() > deadline) throw new Error(`complete: ${a.status}`);
      await named(Date.now() + 500);
    }
  };

  for (let round = 1; round <= rounds; round++) {
    for (const [victim, delay] of [["activity-service", 0], ["activity-service", 60], ["postgres", 20], ["leaderboard-service", 30], ["kafka", 10]] as const) {
      const ride = madeUp({ count: 1500 + round });
      rides.push({ who: ada, ride });
      for (let first = 0; first < ride.points.length; first += 1000) await ada.putPoints(ride, first, ride.points.slice(first, first + 1000));
      const sent = ada.complete(ride).catch((e) => ({ status: 0, body: { code: e.message.slice(0, 60) } }));
      await named(Date.now() + delay);
      await kill(victim);
      const first = await sent;
      await named(Date.now() + 3000);
      await start(victim);
      const saved = await persist(ride);
      check(saved.points === ride.points.length, `round ${round}: ${victim} killed ${delay} ms after completing was sent: saved, the first answer was ${first.status} ${first.body?.code ?? ""}`);
      await within(120, `${victim} is ready`, async () => (await ada.call("GET", "/api/system/health")).body?.status === "UP", 1000);
    }
    // A correction and a deletion with leaderboard-service killed right after.
    const changed = madeUp({ count: 300 });
    rides.push({ who: ada, ride: changed });
    await persist(changed);
    await within(15, "counted", async () => (await ada.call("GET", "/api/leaderboards/RIDE?window=day")).status === 200, 500);
    const patched = await ada.call("PATCH", Athlete.path("ada", changed.id), { type: "RUN" });
    await kill("leaderboard-service");
    await named(Date.now() + 3000);
    await start("leaderboard-service");
    check(patched.status === 200, `round ${round}: the correction answered 200 with leaderboard-service killed right after`, patched.status);
    changed.type = "RUN";
    const doomed = madeUp({ count: 300 });
    await persist(doomed);
    const deleted = await ada.call("DELETE", Athlete.path("ada", doomed.id));
    await kill("kafka");
    await named(Date.now() + 3000);
    await start("kafka");
    check(deleted.status === 204, `round ${round}: a deletion with Kafka killed right after: 204`, deleted.status);
    await within(120, "everything ready", async () => (await ada.call("GET", "/api/system/health")).body?.status === "UP", 1000);
  }

  // A ride of 50,000 points, and one of 50,001.
  const long = madeUp({ count: 50_000 });
  rides.push({ who: ada, ride: long });
  const t = Date.now();
  const saved = await persist(long);
  check(saved.points === 50_000, `50,000 points saved in ${since(t)}`, `${saved.distanceMeters} m`);
  const route = await ada.call("GET", `${Athlete.path("ada", long.id)}/route`, undefined, { seconds: 30 });
  check(route.status === 200 && route.body.points.lat.length === 50_000, "its route comes back whole", route.status);
  const tooLong = madeUp({ count: 50_001 });
  const last = await ada.putPoints(tooLong, 50_000, tooLong.points.slice(50_000));
  const whole = await ada.call("PUT", `${Athlete.path("ada", tooLong.id)}/points/49001`, columns(tooLong.points.slice(49_001)));
  const done = await ada.complete(tooLong);
  check(last.status === 400 && whole.status === 400 && done.status === 400, "50,001 points: refused, 400", `${last.status} ${whole.status} ${done.status} ${done.body?.code ?? ""}`);

  await audit(rides, 120);
  await logged(began);
}, ["activity-service", "postgres", "leaderboard-service", "kafka"]);
