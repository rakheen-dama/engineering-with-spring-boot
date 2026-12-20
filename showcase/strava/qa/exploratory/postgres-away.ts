// Postgres is killed for 20 s: what people are told meanwhile, and whether anything is lost. Not a journey.
//   node exploratory/postgres-away.ts
import { Athlete, madeUp } from "../support/api.ts";
import { kill, start } from "../support/stack.ts";
import { named, within } from "../support/wait.ts";
import { attempt, audit, check, logged, main, since } from "./lib.ts";

await main(async () => {
  const began = Date.now();
  const [ada, ben] = [new Athlete("ada"), new Athlete("ben")];
  const before = madeUp({ count: 1500 });
  check((await ada.putPoints(before, 0, before.points.slice(0, 1000))).status === 204, "a ride is half sent");
  const live = madeUp({ count: 30, end: Date.now() + 60_000 });
  check((await ada.share(live, 1, 0)).status === 204, "Ada shares a ride");
  const board = async () => (await ada.call("GET", "/api/leaderboards/RIDE")).status;
  check((await board()) === 200, "the boards are there");

  await kill("postgres");
  const killed = Date.now();
  const told = async (what: string, fn: () => Promise<{ status: number; body: any }>) => {
    const asked = Date.now();
    const a = await fn().catch((e) => ({ status: 0, body: { code: e.message } }));
    check(a.status === 503 && ["database-unavailable", "busy"].includes(a.body?.code), `${what} says 503 database-unavailable`, `${a.status} ${a.body?.code} after ${since(asked)}`);
  };
  try {
    await Promise.all([
      told("the feed", () => ben.call("GET", "/api/feed")),
      told("friends", () => ben.call("GET", "/api/friends")),
      told("saving points", () => ada.putPoints(before, 1000, before.points.slice(1000))),
      told("completing", () => ada.complete(before)),
    ]);
    for (let n = 2; Date.now() < killed + 20_000; n++) {
      const next = Date.now() + 2000;
      const [sent, seen] = [await ada.share(live, n, n - 1), await ben.follow("ada")];
      if (sent.status !== 204 || seen.status !== 200) check(false, "following goes on without Postgres", `${sent.status}, ${seen.status}`);
      await named(next);
    }
    check((await board()) === 200, "the boards are still read from Redis");
  } finally {
    await start("postgres");
  }
  const started = Date.now();
  await attempt("the feed is back", () => within(60, "the feed", async () => (await ben.call("GET", "/api/feed")).status === 200));
  console.log(`      ${since(started)} after Postgres' start`);
  check((await ada.putPoints(before, 1000, before.points.slice(1000))).status === 204, "the rest of the ride is sent");
  const done = await ada.complete(before);
  check(done.status === 200, "and it is complete: the first half had stayed", `${done.status} ${done.body?.code ?? ""}`);
  await audit([{ who: ada, ride: before }]);
  await logged(began);
}, ["postgres"]);
