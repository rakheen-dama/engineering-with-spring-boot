// Kafka loses everything it has while people ride, save and change their friendships; then Redis does, so that the copy of the friendships can only
// come from the new topic. Somebody withdrawn must never see a friend again, whoever was accepted must, and every ride counts once. Not a journey.
//   node exploratory/kafka-lost.ts
// Kafka goes on with an empty folder outside its volume (compose.kafka-anew.yaml); the next `../run.sh up` brings back what it had before.
import { execFileSync } from "node:child_process";
import { Athlete, madeUp, type Ride } from "../support/api.ts";
import { PROJECT } from "../support/env.ts";
import { Follower } from "../support/live.ts";
import { kill, start, waitingEvents } from "../support/stack.ts";
import { named, within } from "../support/wait.ts";
import { APP, attempt, audit, check, logged, main, since } from "./lib.ts";

await main(async () => {
  const began = Date.now();
  const run = Date.now().toString(36);
  const [ann, stays, leaves, joins, left] = ["ann", "stays", "leaves", "joins", "left"].map((n) => new Athlete(`qa-${n}-${run}`));
  for (const p of [ann, stays, leaves, joins, left]) await p.json("PUT", `/api/athletes/${p.id}`, { name: p.id, country: "NO" });
  const friends = (p: Athlete) => Promise.all([ann.befriend(p.id), p.befriend(ann.id)]);
  for (const p of [stays, leaves, left]) await friends(p);
  const rides: { who: Athlete; ride: Ride }[] = [];
  const save = async (count: number) => {
    const ride = madeUp({ count });
    await ann.save(ride);
    rides.push({ who: ann, ride });
  };
  await save(500);

  const live = madeUp({ count: 900, end: Date.now() + 1_800_000 });
  let riding = true;
  const ride = (async () => {
    for (let n = 1, taken = 0; riding; n++) {
      const next = Date.now() + 1000;
      if ((await ann.share(live, n, Math.max(taken, n - 100)).catch(() => null))?.status === 204) taken = n;
      await named(next);
    }
  })();
  const sees = (p: Athlete) => async () => (await p.follow(ann.id)).status === 200;
  await within(15, "friends follow", sees(left));
  await ann.unfriend(left.id);
  await within(15, "the one who was withdrawn can't any more", async () => !(await sees(left)()));
  await within(15, "the others can", async () => (await sees(stays)()) && (await sees(leaves)()));
  await within(15, "everything has been told", async () => (await waitingEvents()) === 0);
  const never = new Follower(left, ann.id, 300);
  const always = new Follower(stays, ann.id, 300);

  try {
    await kill("kafka");
    await ann.unfriend(leaves.id);
    await friends(joins);
    await save(700);
    check(await sees(stays)(), "following goes on without Kafka");
    const lost = Date.now();
    execFileSync("docker", ["compose", "-p", PROJECT, "-f", `${APP}/compose.yaml`, "-f", `${import.meta.dirname}/compose.kafka-anew.yaml`, "--env-file", `${APP}/.env`,
      "up", "-d", "--no-deps", "kafka"], { stdio: ["ignore", "ignore", "pipe"], env: { ...process.env, KAFKA_ANEW: `anew-${run}` } });
    await attempt("with an empty Kafka, whoever was withdrawn meanwhile can't follow, whoever was accepted can", () =>
      within(90, "both", async () => !(await sees(leaves)()) && (await sees(joins)())));
    console.log(`      ${since(lost)} after Kafka began anew`);
    await save(900);
    const gone = new Follower(leaves, ann.id, 300);
    await attempt("everything has been told to the new Kafka", () => within(90, "told", async () => (await waitingEvents()) === 0, 1000));
    check(!always.answers.some((a) => a.status !== 200), "a friend follows all the while", always.answers.filter((a) => a.status !== 200).length);

    await kill("redis");
    await start("redis");
    const empty = Date.now();
    await attempt("with an empty Redis too, the friends can follow again", () => within(60, "both", async () => (await sees(stays)()) && (await sees(joins)()), 300));
    console.log(`      ${since(empty)} after Redis' start`);
    await save(300);
    await named(Date.now() + 10_000); // what comes late, comes now
    await Promise.all([never.end(), gone.end(), always.end()]);
    check(!never.answers.some((a) => a.status === 200), "the one withdrawn before never can", `${never.answers.length} polls`);
    check(!gone.answers.some((a) => a.status === 200), "nor the one withdrawn while Kafka was away", `${gone.answers.length} polls`);
  } finally {
    riding = false;
    await ride;
    await Promise.all([never.end(), always.end()]);
  }
  await audit(rides);
  await logged(began);
}, ["kafka", "redis"]);
