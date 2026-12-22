// Many phones save rides and share live while friends poll, all at once; then the books. Not a journey.
//
//   node load/crowd.ts [phones=60] [seconds=60] [what to kill in the middle, or none] [seconds away=15]
//   What to kill: services by commas, a second copy as activity-service:2.
//
// Looks for lost and double counted activities and for answers the contract doesn't promise. Half of the saving requests are sent twice, a tenth of the
// first tries is cut off without waiting for an answer, and chunks come in any order: what phones with a bad network do. It is people of
// its own (qa-crowd-…), who stay. Its times mean something on a quiet machine only.
import { Athlete, madeUp, type Answer, type Ride } from "../support/api.ts";
import { notOnce, asPoll, type Poll } from "../support/live.ts";
import { container, kill, start } from "../support/stack.ts";
import { named } from "../support/wait.ts";
import { audit, check, logged, main, since } from "../exploratory/lib.ts";

const [phones, seconds] = [Number(process.argv[2] ?? 60), Number(process.argv[3] ?? 60)];
const victims = (process.argv[4] ?? "none").split(",").filter((v) => v !== "none").map((v) => ({ service: v.split(":")[0], copy: Number(v.split(":")[1] ?? 1) }));
const away = Number(process.argv[5] ?? 15);
/** A phone stops for good only on a 4xx with a code (recording.md, "Answers"). */
const again = ({ status, body }: Answer) => [0, 401, 408, 429].includes(status) || status >= 500 || (status >= 400 && !body?.code);

const answers = new Map<string, number>();
const times: Record<string, number[]> = {};
async function call(what: string, fn: () => Promise<Answer>): Promise<Answer> {
  const began = Date.now();
  const answer = await fn().catch(() => ({ status: 0, body: null }) as Answer);
  (times[what] ??= []).push(Date.now() - began);
  const kind = `${what} ${answer.status} ${answer.body?.code ?? ""}`.trim();
  answers.set(kind, (answers.get(kind) ?? 0) + 1);
  return answer;
}

/** As a phone (recording.md, "Answers"): tries again until it is there. */
async function saveLikeAPhone(who: Athlete, ride: Ride, until: number): Promise<boolean> {
  const firsts = Array.from({ length: Math.ceil(ride.points.length / 1000) }, (_, i) => i * 1000).sort(() => Math.random() - 0.5);
  const tryIt = async (what: string, fn: (seconds: number) => Promise<Answer>): Promise<Answer> => {
    if (Math.random() < 0.1) await fn(0.02).catch(() => {}); // the connection breaks; the server may have it or not
    for (let pause = 500; ; pause = Math.min(5000, pause * 2)) {
      const answer = await call(what, () => fn(15));
      if (!again(answer) || Date.now() > until) return answer;
      await named(Date.now() + pause * (0.5 + Math.random() / 2));
    }
  };
  const put = (first: number) => (s: number) => who.call("PUT", `${Athlete.path(who.id, ride.id)}/points/${first}`, { lat: ride.points.slice(first, first + 1000).map((p) => p.lat), lon: ride.points.slice(first, first + 1000).map((p) => p.lon), at: ride.points.slice(first, first + 1000).map((p) => p.at) }, { seconds: s });
  const complete = (s: number) => who.call("PUT", Athlete.path(who.id, ride.id), { type: ride.type, states: ride.states, points: ride.points.length }, { seconds: s });
  await Promise.all(firsts.map((first) => tryIt("points", put(first))));
  const done = await Promise.all(Math.random() < 0.5 ? [tryIt("complete", complete), tryIt("complete", complete)] : [tryIt("complete", complete)]);
  return done.every((d) => d.status === 200);
}

await main(async () => {
  const began = Date.now();
  const people = Array.from({ length: phones }, (_, i) => new Athlete(`qa-crowd-${i + 1}`));
  for (const [i, p] of people.entries()) await p.json("PUT", `/api/athletes/${p.id}`, { name: `QA crowd ${i + 1}`, country: ["GB", "NO", "ZA", "KE"][i % 4] });
  const friendOf = (i: number) => people[(i + 1) % people.length];
  for (const [i, p] of people.entries()) await Promise.all([p.befriend(friendOf(i).id), friendOf(i).befriend(p.id)]);
  console.log(`${phones} people, each a friend of the next, after ${since(began)}`);

  const rides: { who: Athlete; ride: Ride }[] = [];
  const unsaved: string[] = [];
  const end = Date.now() + seconds * 1000;
  const polled = new Map<string, Poll[]>();
  const outageInTheMiddle = async () => {
    if (!victims.length) return;
    await named(Date.now() + (seconds * 1000) / 3);
    const killed = Date.now();
    try {
      for (const v of victims) await kill(v.service, v.copy);
      console.log(`killed: ${process.argv[4]}`);
      await named(killed + away * 1000);
    } finally {
      for (const v of victims) await start(v.service, v.copy);
      console.log(`started again after ${since(killed)}`);
    }
  };
  await Promise.all([
    outageInTheMiddle(),
    // Saving: one ride after the other, of 200 to 2,500 points, on different days.
    ...people.map(async (who) => {
      while (Date.now() < end) {
        const ride = madeUp({ count: 200 + Math.floor(Math.random() * 2300), end: Date.now() - Math.floor(Math.random() * 40) * 86_400_000 - 5000, type: Math.random() < 0.5 ? "RUN" : "RIDE" });
        rides.push({ who, ride });
        if (!(await saveLikeAPhone(who, ride, end + 120_000))) unsaved.push(`${who.id}/${ride.id}`);
        await named(Date.now() + 1000 + Math.random() * 2000);
      }
    }),
    // Sharing live: a point every 2 s, with what wasn't taken before.
    ...people.map(async (who) => {
      const ride = madeUp({ count: seconds, end: Date.now() + seconds * 2000 });
      for (let n = 1, taken = 0; Date.now() < end && n < ride.points.length; n++) {
        const next = Date.now() + 2000;
        if ((await call("live update", () => who.share(ride, n, Math.max(taken, n - 100)))).status === 204) taken = n;
        await named(next);
      }
    }),
    // Following the next one, with the cursor.
    ...people.map(async (who, i) => {
      let cursor: { activity: string; since: number } | undefined;
      const got: Poll[] = [];
      polled.set(who.id, got);
      while (Date.now() < end) {
        const next = Date.now() + 2000;
        const { status, body } = await call("poll", () => who.follow(friendOf(i).id, cursor));
        if (status === 200) {
          got.push(asPoll(Date.now(), status, body));
          cursor = { activity: body.activityId, since: body.next };
        }
        await named(next);
      }
    }),
    // And looking at the feed and the boards.
    ...people.slice(0, Math.ceil(phones / 4)).map(async (who) => {
      while (Date.now() < end) {
        await call("feed", () => who.call("GET", "/api/feed"));
        await call("board", () => who.call("GET", "/api/leaderboards/RIDE?window=week"));
        await named(Date.now() + 1000);
      }
    }),
  ]);
  console.log(`${rides.length} rides saved, ${rides.reduce((s, r) => s + r.ride.points.length, 0)} points, after ${since(began)}`);
  console.table(Object.fromEntries(Object.entries(times).map(([what, all]) => {
    const sorted = all.sort((a, b) => a - b);
    const at = (q: number) => sorted[Math.min(sorted.length - 1, Math.floor(q * sorted.length))];
    return [what, { calls: all.length, "p50 ms": at(0.5), "p95 ms": at(0.95), "p99 ms": at(0.99) }];
  })));
  for (const [kind, n] of [...answers].sort()) console.log(`  ${String(n).padStart(6)} x ${kind}`);

  const fine = /^(points 204|complete 200|live update 204|poll 200|poll 404 not-live|feed 200|board 200)$/;
  const overload = /(503 busy|poll 503 being-rebuilt)$/;
  const outage = /(^\S.* 0|502 upstream-unavailable|504 upstream-timeout|503 (database|live|leaderboards)-(un)?available|503 being-rebuilt)$/;
  const odd = [...answers.keys()].filter((k) => !fine.test(k) && !overload.test(k) && !(victims.length && outage.test(k)));
  check(!odd.length, "only answers that the contract promises", odd.join(", "));
  check(!unsaved.length, "every phone got its rides saved", unsaved.slice(0, 5).join(", "));
  // If live-service's Redis was away, sessions begin anew: then a point may rightly come again.
  if (!victims.some((v) => v.service === "redis")) {
    const twice = [...polled].flatMap(([who, got]) => {
      const activity = got.at(-1)?.activity;
      const found = activity ? notOnce(got, activity) : "no point came at all";
      return found ? [`${who}: ${found}`] : [];
    });
    check(!twice.length, "every live point came to its follower exactly once", twice.slice(0, 5).join("; "));
  }
  await audit(rides, 120);
  if (process.env.QA_LOGS !== "no") await logged(began);
}, victims.filter((v) => v.copy === 1).map((v) => v.service), victims.map((v) => container(v.service, v.copy)));
