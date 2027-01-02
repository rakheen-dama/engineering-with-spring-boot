// Readers who scroll through their feed as fast as it is answered, more and more of them at once, and a small table. Not a journey.
//   node load/feed-pages.ts [readers at once=1,5,20,40] [seconds each=15]
// Every page is checked: no post twice, newest first, and the feed the same as read by one alone. What it says about time holds on a quiet machine only
// (showcase-kit's quiet.sh). PLAN.md asks for a page within 500 ms.
import { check, main, same } from "../exploratory/lib.ts";
import type { Who } from "../support/screen.ts";
import { photo } from "../support/files.ts";
import { wholeFeed, type Feed } from "../support/posting.ts";
import { within } from "../support/wait.ts";

const crowds = (process.argv[2] ?? "1,5,20,40").split(",").map(Number);
const seconds = Number(process.argv[3] ?? 15);
const READERS: Who[] = ["ana", "cleo", "dan"];
const at = (all: number[], part: number) => (all.length ? Math.round(all.toSorted((a, b) => a - b)[Math.min(all.length - 1, Math.ceil(part * all.length) - 1)]) : null);

await main(Object.fromEntries(READERS.map((r) => [r, r === "dan" ? ["ben"] : ["ben", "the-gallery"]])), async (scene) => {
  const { people } = scene;
  // At least three pages for everybody: fewer would be no scrolling.
  const file = await photo("load", { seed: 181, width: 900, height: 700 });
  const has = (await wholeFeed(people.dan)).length;
  if (has < 50) await scene.has("ben", file, Array.from({ length: 50 - has }, (_, i) => `to scroll through ${i + 1}`));
  const [newest] = await scene.has("the-gallery", file, ["on our walls"]);
  const truth = new Map<Who, string[]>();
  for (const r of READERS) truth.set(r, await within(30, `${r}'s feed is whole`, async () => {
    const ids = (await wholeFeed(people[r])).map((p) => p.id);
    // The newest posts of a popular account are kept for 3 s (contracts/feeds.md): until then a feed is rightly without this one.
    return ids.length >= 50 && (r === "dan" || ids.includes(newest)) && ids;
  }));

  const table: Record<string, object> = {};
  for (const crowd of crowds) {
    const [times, problems] = [[] as number[], new Map<string, number>()];
    const wrong = (what: string) => void problems.set(what, (problems.get(what) ?? 0) + 1);
    const sources: Record<string, number> = { stored: 0, built: 0, partial: 0 };
    let feeds = 0;
    const until = Date.now() + seconds * 1000;
    await Promise.all(Array.from({ length: crowd }, async (_, i) => {
      const who = READERS[i % READERS.length];
      while (Date.now() < until) {
        const ids: string[] = [];
        let cursor: string | null = null;
        do {
          const from = performance.now();
          const answer = await people[who].call("GET", `/api/feed?limit=20${cursor ? `&cursor=${cursor}` : ""}`).catch((e) => ({ status: 0, body: { code: e.message } as any }));
          times.push(performance.now() - from);
          if (answer.status !== 200) { wrong(`${answer.status} ${answer.body?.code}`); break; }
          const page = answer.body as Feed;
          if (page.partial) { sources.partial++; break; } // allowed when a neighbour was too slow (contracts/feeds.md); then this feed isn't compared
          sources[page.source]++;
          if (page.nextCursor && page.nextCursor === cursor) { wrong("the same cursor again"); break; }
          ids.push(...page.items.map((p) => p.id));
          if (!same(ids, truth.get(who)!.slice(0, ids.length))) { wrong("a page isn't what follows"); break; }
          cursor = page.nextCursor;
          if (!cursor) {
            feeds++;
            if (!same(ids, truth.get(who)!)) wrong(`the feed ends too early: ${truth.get(who)!.length - ids.length} missing`);
          }
        } while (cursor && Date.now() < until);
      }
    }));
    table[`${crowd} at once`] = { pages: times.length, "pages a second": Math.round(times.length / seconds), "p50 ms": at(times, 0.5), "p95 ms": at(times, 0.95), "p99 ms": at(times, 0.99), "slowest ms": at(times, 1), ...sources, "whole feeds": feeds };
    check(problems.size === 0 && feeds > 0, `${crowd} at once: every page is answered, and right`, [...problems].map(([what, n]) => `${n} x ${what}`).join("; ") || `${feeds} whole feeds`);
  }
  console.table(table);
});
