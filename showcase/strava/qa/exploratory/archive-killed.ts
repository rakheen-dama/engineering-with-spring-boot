// activity-service is killed again and again while it moves old routes to storage, and people delete some of them meanwhile. No route may be lost, none
// may stay behind, and no copy of a deleted one. Not a journey.
//   node exploratory/archive-killed.ts [times=4]
import { Athlete, madeUp, type Ride } from "../support/api.ts";
import { kill, SHARDS, sql, start, stored } from "../support/stack.ts";
import { within } from "../support/wait.ts";
import { attempt, audit, check, logged, main, since } from "./lib.ts";

const times = Number(process.argv[2] ?? 4);
const months = [4, 5, 6, 7, 8, 9].map((back) => {
  const now = new Date();
  return Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - back, 10, 12);
});

await main(async () => {
  const began = Date.now();
  const people = Array.from({ length: 8 }, (_, i) => new Athlete(`qa-drawer-${i + 1}`));
  for (const p of people) await p.json("PUT", `/api/athletes/${p.id}`, { name: p.id, country: "KE" });
  const rides: { who: Athlete; ride: Ride }[] = [];
  const deleted: { who: Athlete; ride: Ride }[] = [];
  const old = async () => {
    const [n, archived] = (await sql(SHARDS, `/* old */ SELECT count(*), count(*) FILTER (WHERE archived) FROM activities WHERE state = 'COMPLETE' AND athlete_id LIKE 'qa-drawer-%'`))
      .reduce(([a, b], [x, y]) => [a + Number(x), b + Number(y)], [0, 0]);
    return { n, archived };
  };
  const partitions = async () => (await sql(SHARDS, `/* partitions */ SELECT current_database() || ' ' || c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
    WHERE i.inhparent = 'routes'::regclass`)).map(([p]) => p).filter((p) => p.replace(/^\S+ routes_/, "") < new Date(Date.UTC(new Date().getUTCFullYear(), new Date().getUTCMonth() - 3, 1)).toISOString().slice(0, 7).replace("-", "_"));

  for (let time = 1; time <= times; time++) {
    const made = people.flatMap((who) => months.map((end) => ({ who, ride: madeUp({ count: 5000, end: end - Math.floor(Math.random() * 5 * 86_400_000) }) })));
    const before = (await old()).archived;
    await Promise.all(people.map(async (who) => {
      for (const one of made.filter((m) => m.who === who)) await who.save(one.ride, 5000);
    }));
    rides.push(...made);
    // Sooner or later in its work, another one each time.
    const enough = before + Math.floor((made.length * time) / (times + 1));
    const { n, archived } = await within(130, "the archive is at it", async () => {
      const now = await old();
      return now.archived >= enough && now;
    }, 20);
    await kill("activity-service");
    const at = await old();
    check(at.archived < at.n, `killed in the middle, the ${time}. time`, `${at.archived} of ${n} archived (${archived} when it was decided), partitions left: ${(await partitions()).length}`);
    await start("activity-service");
    await within(90, "the feed is back", async () => (await people[0].call("GET", "/api/feed")).status === 200);
    for (const who of people.slice(0, 3)) {
      const one = rides.find((r) => r.who === who)!;
      await within(15, "deleted", async () => (await who.call("DELETE", Athlete.path(who.id, one.ride.id))).status === 204);
      deleted.push(...rides.splice(rides.indexOf(one), 1));
    }
  }
  const last = Date.now();
  await attempt("every old route is archived, and no partition of an old month is left", () => within(130, "so", async () => {
    const { n, archived } = await old();
    return n >= rides.length && n === archived && (await partitions()).length === 0;
  }, 1000));
  console.log(`      ${since(last)} after the last kill`);
  const keys = new Set((await Promise.all(months.flatMap((m) => [m, m - 5 * 86_400_000]).map((m) => new Date(m).toISOString().slice(0, 7)).filter((m, i, all) => all.indexOf(m) === i).map((m) => stored(`${m}/qa-drawer-`)))).flat().map((k) => k.slice(8)));
  const name = ({ who, ride }: { who: Athlete; ride: Ride }) => `${who.id}/${ride.id}`;
  check(rides.every((r) => keys.has(name(r))), "storage has every route", `${keys.size} objects`);
  const still = deleted.map(name).filter((k) => keys.has(k));
  check(!still.length, "and none of a deleted activity", still.join(", "));
  await audit(rides);
  for (const d of deleted) if ((await d.who.call("GET", Athlete.path(d.who.id, d.ride.id))).status !== 404) check(false, "deleted stays deleted", name(d));
  await logged(began);
}, ["activity-service"]);
