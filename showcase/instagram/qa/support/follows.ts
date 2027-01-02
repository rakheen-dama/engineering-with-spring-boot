import type { Person } from "./api.ts";
import { wholeFeed } from "./posting.ts";
import { PEOPLE, type Who } from "./screen.ts";
import { within } from "./wait.ts";

// ACCEPTANCE.md, shared setup: the follows a journey needs and no others among the five, and the readers' feeds opened once.

export type Follows = Partial<Record<Who, Who[]>>;
const everybody = Object.keys(PEOPLE) as Who[];

/** Exactly these follows among the five. Each change is waited for, until the reader's feed shows it. */
export async function setFollows(people: Record<Who, Person>, wanted: Follows) {
  const readers = everybody.filter((who) => wanted[who]?.length);
  const before = new Map<Who, number>();
  for (const who of readers) before.set(who, (await people[who].json("GET", "/api/feed")).revision);

  const changes = new Map<Who, number>();
  for (const who of everybody) {
    const { items } = await people[who].json<{ items: { id: Who; followedByMe: boolean }[] }>("GET", "/api/people");
    const missing = everybody.filter((other) => !items.some((i) => i.id === other));
    if (missing.length) throw new Error(`the People page has no ${missing.join(", ")}`);
    for (const { id, followedByMe } of items) {
      const should = wanted[who]?.includes(id) ?? false;
      if (id === who || followedByMe === should) continue;
      await people[who].json(should ? "PUT" : "DELETE", `/api/people/${id}/follow`);
      changes.set(who, (changes.get(who) ?? 0) + 1);
    }
  }
  // Its followers are put in, and with them its flag, in the background once follow-service is ready.
  const followers = 60 + everybody.filter((who) => wanted[who]?.includes("the-gallery")).length;
  let now = "nobody knows what";
  await within(30, `The Gallery has ${followers} followers, 60 of them seeded, and is popular`, async () => {
    const gallery = await people.ana.json("GET", "/api/people/the-gallery");
    now = `${gallery.followers} followers, ${gallery.popular ? "" : "not "}popular`;
    return gallery.followers === followers && gallery.popular;
  }).catch((e) => {
    throw new Error(`${e.message}; it has ${now}`);
  });

  for (const who of readers) {
    // Every change adds one to the revision once it is done (contracts/feeds.md).
    await within(30, `${who}'s feed is what ${who} follows now`, async () => {
      const { revision } = await people[who].json("GET", "/api/feed?limit=1");
      if (revision < before.get(who)! + (changes.get(who) ?? 0)) return false;
      const [feed, follows] = [await wholeFeed(people[who]), wanted[who]!];
      const newest = await Promise.all(follows.map(async (author) => (await people[who].json("GET", `/api/people/${author}/posts?limit=1`)).items[0]?.id));
      return feed.every((p) => follows.includes(p.authorId as Who)) && newest.every((id) => !id || feed.some((p) => p.id === id));
    }, 500);
  }
}
