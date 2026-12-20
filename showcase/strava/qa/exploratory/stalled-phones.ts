// Phones that fall silent in the middle of an upload, and readers that stop reading, as many as the gateway gives one service: does everybody else get
// their feed and boards? Not a journey.
//   node exploratory/stalled-phones.ts
import { connect, type Socket } from "node:net";
import { Athlete, madeUp, uuid7 } from "../support/api.ts";
import { BASE_URL } from "../support/env.ts";
import { container, docker } from "../support/stack.ts";
import { check, logged, main, since } from "./lib.ts";

const PLACES = 60; // api.max-requests-per-service
const { hostname, port } = new URL(BASE_URL);

/** Asks for each of these over and over for a while; says how long each wasn't answered 200, and the slowest answer. */
async function everybodyElse<T extends string>(paths: Record<T, string>, seconds: number) {
  const until = Date.now() + seconds * 1000;
  const result = {} as Record<T, { answers: number; refused: Record<string, number>; longest: number; slowest: number }>;
  await Promise.all((Object.entries(paths) as [T, string][]).map(async ([what, path]) => {
    const seen = (result[what] = { answers: 0, refused: {} as Record<string, number>, longest: 0, slowest: 0 });
    const ben = new Athlete("ben");
    for (let badSince = 0; Date.now() < until; await new Promise((r) => setTimeout(r, 100))) {
      const asked = Date.now();
      const { status, body } = await ben.call("GET", path).catch((e) => ({ status: 0, body: { code: e.message } }));
      seen.answers++;
      seen.slowest = Math.max(seen.slowest, Date.now() - asked);
      if (status === 200) badSince = 0;
      else {
        badSince ||= asked;
        seen.longest = Math.max(seen.longest, Date.now() - badSince);
        const kind = `${status} ${body?.code}`;
        seen.refused[kind] = (seen.refused[kind] ?? 0) + 1;
      }
    }
  }));
  for (const [what, r] of Object.entries<(typeof result)[T]>(result)) console.log(`      ${what}: ${r.answers} answers, slowest ${r.slowest} ms, refused ${JSON.stringify(r.refused)}, at most ${r.longest} ms long`);
  return result;
}

await main(async () => {
  const began = Date.now();
  const ada = new Athlete("ada");
  const long = madeUp({ count: 50_000 });
  await ada.save(long, 5000);
  const looks = { feed: "/api/feed", friends: "/api/friends", "a board": "/api/leaderboards/RIDE?window=week", "who is out": "/api/live" };

  const heard: string[] = [];
  const phones: Socket[] = [];
  const stopped = Date.now();
  for (let i = 0; i < PLACES; i++) {
    const phone = connect(Number(port), hostname);
    phone.on("error", () => {});
    phone.once("data", (d) => heard.push(`${String(d).slice(9, 12)} after ${since(stopped)}`));
    phone.write(`PUT ${Athlete.path("ada", uuid7(Date.now()))}/points/0 HTTP/1.1\r\nHost: a\r\nX-Acting-As: ada\r\nContent-Type: application/json\r\nContent-Length: 34000\r\n\r\n${"1".repeat(12_000)}`);
    phones.push(phone);
  }
  console.log(`${PLACES} uploads have stopped halfway`);
  const beside = await everybodyElse(looks, 20);
  phones.forEach((p) => p.destroy());
  check(Object.values(beside).every((r) => !Object.keys(r.refused).length), "uploads that stop halfway keep nobody from reading");
  for (const [status, all] of Object.entries(Object.groupBy(heard, (h) => h.slice(0, 3)))) console.log(`      ${all!.length} phones heard ${all![0]} to ${all!.at(-1)}`);
  check(heard.filter((h) => h.startsWith("503")).length > 0, "setup: they did take every place there is for uploads");

  // From inside compose's network: between the host and a container Docker's own proxy would read the answers for them.
  const address = `http://gateway:31100${Athlete.path("ada", long.id)}/route`;
  const readers = docker(["exec", container("rustfs"), "sh", "-c", `curl -sS --http1.1 -Z --parallel-immediate --parallel-max ${PLACES} --limit-rate 1 --max-time 60 -H 'X-Acting-As: ada' ${`-o /dev/null ${address} `.repeat(PLACES)} 2>&1 | sort | uniq -c`], { seconds: 90 }).catch((e) => e.message);
  console.log(`${PLACES} readers of a route of 50,000 points stop in the middle`);
  const meanwhile = await everybodyElse(looks, 30);
  for (const what of ["a board", "who is out"] as const) check(!Object.keys(meanwhile[what].refused).length, `readers of routes that stop keep nobody from ${what}`);
  check(Math.max(meanwhile.feed.longest, meanwhile.friends.longest) <= 12_000, "and from the same service for 12 s at most", `${meanwhile.feed.longest} and ${meanwhile.friends.longest} ms`);
  console.log(`      curl said: ${String(await readers).trim().slice(0, 600)}`);
  check((await new Athlete("ben").call("GET", "/api/feed")).status === 200, "and afterwards everything is as before");
  await logged(began);
});
