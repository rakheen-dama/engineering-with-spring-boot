// Every service is started while Redis, then Kafka, then Postgres is away: what works meanwhile, and that all is well once it is back. Not a journey.
//   node exploratory/started-without.ts [redis,kafka,postgres]
import { Athlete, health, madeUp, type Ride } from "../support/api.ts";
import { container, docker, kill, look, start } from "../support/stack.ts";
import { within } from "../support/wait.ts";
import { attempt, audit, check, logged, main, since } from "./lib.ts";

const services = ["gateway", "activity-service", "live-service", "leaderboard-service", "companions"];
const away = (process.argv[2] ?? "redis,kafka,postgres").split(",");
/** Which services can't be ready without it, and what the API says then. */
const WITHOUT: Record<string, { down: string[]; feed: RegExp; board: RegExp; live: RegExp; save: boolean }> = {
  redis: { down: ["live-service", "leaderboard-service"], feed: /^200/, board: /^503 leaderboards-unavailable/, live: /^503 live-unavailable/, save: true },
  kafka: { down: [], feed: /^200/, board: /^200/, live: /^200/, save: true },
  // The two with a database can't migrate it: they end, and compose starts them again and again.
  postgres: { down: ["activity-service", "leaderboard-service"], feed: /^50[234] /, board: /^50[234] /, live: /^200/, save: false },
};

await main(async () => {
  const [ada, ben] = [new Athlete("ada"), new Athlete("ben")];
  const rides: { who: Athlete; ride: Ride }[] = [];
  for (const what of away) {
    const began = Date.now();
    const { down, feed, board, live, save } = WITHOUT[what];
    const out = madeUp({ count: 100, end: Date.now() + 200_000 });
    if (what !== "redis") check((await ada.share(out, 1, 0)).status === 204, "Ada is out");
    await kill(what);
    await docker(["restart", "-t", "30", ...services.map((s) => container(s))], { seconds: 120 });
    const restarted = Date.now();
    await attempt(`without ${what}: ready but for ${down.join(" and ") || "nobody"}`, () => within(90, "so", async () => {
      const now = (await health()).services;
      return services.filter((s) => s !== "gateway").every((s) => (now[s] === "UP") === !down.includes(s));
    }, 1000));
    console.log(`      ${since(restarted)} after the start: ${JSON.stringify((await health()).services)}`);
    const says = async (who: Athlete, path: string) => who.call("GET", path).then((a) => `${a.status} ${a.body?.code ?? ""}`, (e) => e.message);
    for (const [name, should, path] of [["the feed", feed, "/api/feed"], ["a board", board, "/api/leaderboards/RIDE"], ["following", live, "/api/athletes/ada/live"]] as const) {
      let said = "";
      await within(15, "", async () => should.test((said = await says(ben, path)))).catch(() => {});
      check(should.test(said), `without ${what}: ${name}`, said);
    }
    if (save) {
      const ride = madeUp({ count: 400 });
      await attempt(`without ${what}: a ride is saved`, () => ada.save(ride));
      rides.push({ who: ada, ride });
    }
    const states = await look(services.map((s) => container(s)));
    if (what !== "postgres") check(states.every((c) => c.status === "running" && c.restarts === 0), `without ${what}: no service ended`, states.filter((c) => c.restarts).map((c) => c.name).join(", "));
    else console.log(`      started again by compose: ${states.filter((c) => c.restarts).map((c) => `${c.name} ${c.restarts} times`).join(", ")}`);
    const back = Date.now();
    await start(what);
    await attempt(`${what} is back: everything is ready`, () => within(90, "ready", async () => (await health()).status === "UP", 500));
    console.log(`      ${since(back)} after ${what}'s start`);
    await attempt("and Ben can follow Ada", () => within(60, "follow", async () => {
      await ada.share(out, 2, 1);
      return (await ben.follow("ada")).status === 200;
    }, 1000));
    await audit(rides);
    await logged(began);
  }
}, [...services, ...away]);
