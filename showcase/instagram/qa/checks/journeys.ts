// The journeys against the fake Halfstop: whole, each must pass; with one thing broken, the journey that is about it must fail, and for that
// reason. Shows that a journey can fail. Says nothing about the app.
//   node checks/journeys.ts [part of a case's name …]      QA_AT_ONCE=2
//   node checks/journeys.ts --ui [part of a case's name …]
// --ui: the real page (../ui/dist, built before) on the fake's API, instead of the fake's own page: do the names of the page and of the journeys fit?
// Then the whole ones, unless names are given; what is broken in the fake's own page isn't broken there.
import { spawn } from "node:child_process";
import { appendFileSync, existsSync, mkdirSync, openSync, readFileSync, writeFileSync } from "node:fs";

interface Case {
  journey: string;
  broken?: string;
  /** It isn't broken for this one: it must pass all the same, and its output say this. */
  fine?: boolean;
  /** What its failure must say. */
  says?: RegExp;
  config?: string;
  /** One of the scripts instead of a journey. */
  script?: string[];
  /** run.sh's samples are still being made when it begins. */
  samples?: boolean;
  /** It looks at a page. */
  page?: boolean;
}
const cases: Case[] = [
  ...["j0", "j1", "j2", "j3", "j4", "j5", "j6", "j7", "j8"].map((journey) => ({ journey })),
  { journey: "j0", broken: "samples", fine: true, samples: true, says: /waiting until the samples are made[\s\S]*samples: done: 9 of 9 are posted[\s\S]*1 passed/ },
  { journey: "j1", broken: "crashes-quietly", says: /no container ends by itself: \S+-post-service-1 crashed and came back/ },
  { journey: "j1", broken: "sqs-unhealthy", says: /setup: .*\S+-sqs-1 is running, unhealthy/ },
  { journey: "j1", broken: "few-fans", says: /setup: not within .*The Gallery has 60 followers, 60 of them seeded, and is popular; it has 0 followers, not popular/ },
  { journey: "j1", broken: "slow-photo", says: /within 15 s it tops Ana's feed/ },
  { journey: "j1", broken: "slow-look", says: /within 15 s it tops Ana's feed/ },
  { journey: "j1", broken: "original-left", says: /original\.jpg holds EXIF, GPS, XMP/ },
  { journey: "j1", broken: "one-file-more", says: /these files are published, and no others[\s\S]*240\.jpg/ },
  { journey: "j1", broken: "bytes-by-worker", says: /nothing of it went anywhere else[\s\S]*thumbnail: 1\d{6} bytes/ },
  { journey: "j1", broken: "no-caption", says: /it tops Ana's feed, with its caption/ },
  { journey: "j1", broken: "lying", says: /upright: taller than wide/ },
  { journey: "j1", broken: "upside-down", says: /the right corner at the top left.*topLeft is [\d,]+, which is bottomRight/ },
  { journey: "j1", broken: "bytes-to-app", says: /nothing of it went anywhere else[\s\S]*thumbnail: 300000 bytes/ },
  { journey: "j1", broken: "one-size", says: /the phone's file is smaller/ },
  { journey: "j1", broken: "fetches-both", says: /it fetched no larger one beside it/ },
  { journey: "j1", broken: "no-cache", says: /X-Cache-Status[\s\S]*Expected: "HIT"/ },
  { journey: "j1", broken: "gps-left", says: /640\.jpg holds EXIF, GPS/ },
  { journey: "j1", broken: "exif-in-webp", says: /1080\.webp holds EXIF, GPS/ },
  { journey: "j2", broken: "one-partial", fine: true, says: /1 partial answer/ },
  { journey: "j2", broken: "partial-lasts", says: /feed is partial, and still is after 5 s: popular-accounts/ },
  { journey: "j2", broken: "video-below", says: /above Cleo's two photos/ },
  { journey: "j2", broken: "twice", says: /exactly once/ },
  { journey: "j2", broken: "video-early", says: /while it is processing the video is in the feed of ana/ },
  { journey: "j2", broken: "draft-is-post", says: /the draft's id as a post's address answers 200/ },
  { journey: "j2", broken: "playlist-early", says: /while pieces are being made the playlist answers 200/ },
  { journey: "j2", broken: "no-play", says: /the video plays in Ana's feed: it begins/ },
  { journey: "j3", broken: "sent-twice", says: /only parts 5 to 8 are sent[\s\S]*"4: 200"/ },
  { journey: "j3", broken: "finish-doubles", says: /still one post of Ben's with this caption/ },
  { journey: "j3", broken: "finish-409", says: /once more: 202, with the same post/ },
  { journey: "j3", broken: "other-post-id", says: /once more: 202, with the same post/ },
  { journey: "j4", broken: "door-breaks", says: /the upload door says 502/ },
  { journey: "j4", broken: "no-backfill", says: /within 10 s all 30 are in her feed, between Ben's; 4 of 34/ },
  { journey: "j4", broken: "slow-backfill", says: /not within 10\.0 s: within 10 s all 30 are in her feed|within 10 s all 30 are in her feed/ },
  { journey: "j4", broken: "offset-pages", says: /no post is repeated[\s\S]*is there twice/ },
  { journey: "j4", broken: "skips-one", says: /all 30 are in her feed|is what the API says|which is every post/ },
  { journey: "j4", broken: "unhidden", says: /none of Dan's posts is on her page, from 1 s after the answer on/ },
  { journey: "j4", broken: "hides-once", says: /none of Dan's posts is on her page, from 1 s after the answer on/ },
  { journey: "j4", broken: "never-cleared", says: /within 10 s the feed through the API has none of Dan's/ },
  { journey: "j4", broken: "never-cleared-built", says: /within 10 s the feed through the API has none of Dan's/ },
  { journey: "j4", broken: "no-backfill-built", says: /all 30 are stored in Ana's feed/ },
  { journey: "j4", broken: "comes-back", says: /Dan's posts stay out of the feed through the API/ },
  { journey: "j4", broken: "back-without-new", says: /within 10 s his posts are back, all 31; \d+ of 31/ },
  { journey: "j5", broken: "rows-late", fine: true, says: /1 passed/ },
  { journey: "j5", broken: "copies-popular", says: /no row in feed-entries has The Gallery's post/ },
  { journey: "j5", broken: "gallery-last", says: /above Dan's older one/ },
  { journey: "j5", broken: "slow-gallery", says: /has it within 20 s/ },
  { journey: "j6", broken: "loses-some", says: /within 30 s the feed is whole/ },
  { journey: "j6", broken: "loses-last", says: /through the API: the new post and everything from before/ },
  { journey: "j6", broken: "slow-partial", says: /answer \d+, [\d.]+ s after the stop: the API answers within 1 s/ },
  { journey: "j6", broken: "slow-whole", says: /answer 1, [\d.]+ s after the stop: the API answers within 1 s/ },
  { journey: "j6", broken: "partial-unsaid", says: /the limit was over .*the API says partial/ },
  { journey: "j6", broken: "partial-empty", says: /answer \d+, .*: with the stored posts/ },
  { journey: "j6", broken: "page-unsaid", says: /and says that some posts are missing/ },
  { journey: "j6", broken: "post-needs-follow", says: /the draft is announced/ },
  { journey: "j6", broken: "partial-stays", says: /within 30 s the feed is whole/ },
  { journey: "j7", broken: "ends-politely", says: /setup: processing-service was killed, but ended with 143/ },
  { journey: "j7", broken: "video-lost", says: /within 3 minutes of the start there is a post/ },
  { journey: "j7", broken: "two-posts", says: /one post, as soon as it is there/ },
  { journey: "j7", broken: "film-cut", says: /it is 60 s long, not 40/ },
  { journey: "j7", broken: "message-lost", says: /within 60 s of the start (Ana|Cleo) has it/ },
  { journey: "j7", broken: "one-more-copy", says: /one row in feed-entries for each of the two/ },
  { journey: "j8", broken: "text-passes", says: /a text named \.jpg is refused: no, it is posted/ },
  { journey: "j8", broken: "huge-not-a-photo", says: /a photo of 20,000 × 20,000 pixels[\s\S]*picture-too-large/ },
  { journey: "j8", broken: "no-reason", says: /the page says that .* is refused, and why/ },
  { journey: "j8", broken: "refused-slow", says: /within 60 s a video of 3 minutes is refused/ },
  { journey: "j8", broken: "refused-published", says: /nothing of it is published/ },
  { journey: "j8", broken: "good-waits", says: /a good photo, sent right after them, is posted within 30 s/ },
  { journey: "away", script: ["exploratory/away.ts"] },
  { journey: "away", script: ["exploratory/away.ts", "dynamodb"], broken: "says-500", says: /WRONG the feed: 503 database-unavailable within 4 s: 500/ },
  { journey: "away", script: ["exploratory/away.ts", "redis-2"], broken: "needs-redis", says: /WRONG look 1 at the feed without redis-2: 503 posts-unavailable/ },
  { journey: "away", script: ["exploratory/away.ts", "sqs"], broken: "sqs-loses", says: /WRONG once they are back: one post, and a copy for ana each/ },
  { journey: "away", script: ["exploratory/away.ts", "temporal"], broken: "temporal-loses", says: /WRONG once it is back: one post, and a copy for ana each/ },
  { journey: "kills", script: ["exploratory/kills.ts"] },
  { journey: "kills", script: ["exploratory/kills.ts", "edge"], broken: "finish-doubles", says: /WRONG half a minute later each of the 4 is still one post[^\n]*: 2 posts/ },
  { journey: "down-up", script: ["exploratory/down-up.ts"] },
  { journey: "down-up", script: ["exploratory/down-up.ts"], broken: "video-lost", says: /WRONG the video is posted within 3 minutes/ },
  { journey: "down-up", script: ["exploratory/down-up.ts"], broken: "no-hurry", says: /WRONG setup: pieces are still being made when it goes down: 45 of 45/ },
  { journey: "copies", script: ["exploratory/copies.ts", "5"] },
  { journey: "copies", script: ["exploratory/copies.ts", "2"], broken: "no-hurry", says: /WRONG setup: copy 2 of each dies while posts are on their way: 0 of 2/ },
  { journey: "copies", script: ["exploratory/copies.ts", "2"], broken: "message-lost", says: /WRONG copy 1 of each dies: one post, and a copy for ana and cleo each/ },
  { journey: "again", script: ["exploratory/again.ts", "2"] },
  { journey: "again", script: ["exploratory/again.ts", "1"], broken: "by-message", says: /WRONG time 1: unfollowed and followed again at once, all of Dan's are there/ },
  { journey: "access", script: ["exploratory/access.ts"] },
  { journey: "access", script: ["exploratory/access.ts"], broken: "forged-header", says: /WRONG Ana with a forged X-User-Id sees her own drafts/ },
  { journey: "access", script: ["exploratory/access.ts"], broken: "dots-lead-nowhere", says: /WRONG \/api\/drafts\/\.\.\/\.\.\/internal\/drafts\/waiting: 400 before any routing: 404/ },
  { journey: "access", script: ["exploratory/access.ts"], broken: "anybodys-draft", says: /WRONG Ana: GET Ben's draft: 404 not-found: 200/ },
  { journey: "photos", script: ["exploratory/photos.ts"] },
  { journey: "photos", script: ["exploratory/photos.ts"], broken: "lying", says: /WRONG orientation 2: every file is upright[^\n]*topLeft is/ },
  { journey: "photos", script: ["exploratory/photos.ts"], broken: "heic-unsaid", says: /WRONG a HEIC photo is refused, with a sentence/ },
  { journey: "same-moment", script: ["exploratory/same-moment.ts"] },
  { journey: "same-moment", script: ["exploratory/same-moment.ts", "1"], broken: "race-doubles", says: /WRONG round 1: one 201 and nine 200: 201 201/ },
  { journey: "hidden-tab", script: ["exploratory/hidden-tab.ts", "5"], page: true },
  { journey: "hidden-tab", script: ["exploratory/hidden-tab.ts", "5"], broken: "polls-hidden", says: /WRONG hidden for more than 5 s, the page asks for nothing/ },
  { journey: "hidden-tab", script: ["exploratory/hidden-tab.ts", "5"], broken: "sleeps-on", says: /WRONG and asks at once, each of four times/ },
  { journey: "feed-pages", script: ["load/feed-pages.ts", "1,5", "3"] },
  { journey: "feed-pages", script: ["load/feed-pages.ts", "5", "3"], broken: "sometimes-busy", says: /WRONG 5 at once: every page is answered, and right: \d+ x 503 busy/ },
  { journey: "feed-pages", script: ["load/feed-pages.ts", "5", "3"], broken: "stuck-cursor", says: /WRONG 5 at once: every page is answered, and right: [^\n]*\d+ x the same cursor again/ },
];
const nameOf = (c: Case) => `${c.journey} ${c.broken ?? "whole"}`;
const here = import.meta.dirname;
const PORTS = Number(process.env.QA_PORTS ?? 32400);
const UI = process.argv[2] === "--ui" ? `${here}/../../ui/dist` : undefined;
const wanted = process.argv.slice(UI ? 3 : 2);
const chosen = cases.filter((c) => (wanted.length ? wanted.some((w) => nameOf(c).includes(w)) : !UI || (!c.broken && (!c.script || c.page))));
if (UI && !existsSync(`${UI}/index.html`)) throw new Error("setup: ../ui/dist isn't there: build the page first");

const ask = async (url: string, args: string[]) => (await (await fetch(`${url}/__docker`, { method: "POST", body: JSON.stringify({ args, input: "" }) })).json()).out as string;
/** The fake's containers that are down: whatever became of a journey, it has started them again. */
async function stopped(url: string): Promise<string> {
  const names = (await ask(url, ["ps", "-a", "--filter", "label=com.docker.compose.project=showcase-instagram"])).split("\n");
  const found = [];
  for (const name of names) if ((await ask(url, ["inspect", "-f", "{{.State.Running}}", name])) !== "true") found.push(name);
  return found.join(", ");
}

async function run(c: Case, port: number): Promise<string | null> {
  const at = (more: number) => `http://localhost:${port + more}`;
  const folder = `reports/checks/${UI ? "ui-" : ""}${nameOf(c).replaceAll(" ", "-")}`;
  mkdirSync(`${here}/../${folder}`, { recursive: true });
  const env = {
    ...process.env, BASE_URL: at(0), EDGE_URL: at(100), DOOR_URL: at(200), DYNAMODB_URL: `http://127.0.0.1:${port + 300}`, QA_RUN: folder.replace("reports/", ""), QA_PROJECT: "showcase-instagram", QA_VIDEO: process.env.QA_VIDEO ?? "off",
    QA_SECOND_LOOK: "3", QA_FEED_MS: "250", QA_SAMPLES_LOG: `${here}/../${folder}/samples.log`, QA_RUN_SH: `${here}/fake/path/run.sh`, PATH: `${here}/fake/path:${process.env.PATH}`, FORCE_COLOR: "0", ...(UI ? { QA_UI: UI } : {}),
  };
  const log = openSync(`${here}/../${folder}/log.txt`, "w");
  const fake = spawn(process.execPath, [`${here}/fake/app.ts`, String(port), c.broken ?? ""], { env, stdio: ["ignore", "pipe", log] });
  try {
    await new Promise<void>((ok, no) => {
      fake.stdout!.once("data", () => ok());
      fake.once("exit", (code) => no(new Error(`the fake ended with ${code}: see ${folder}/log.txt`)));
    });
    if (c.samples) {
      writeFileSync(env.QA_SAMPLES_LOG, "samples: 3 of 9\n");
      setTimeout(() => appendFileSync(env.QA_SAMPLES_LOG, "samples: done: 9 of 9 are posted\n"), 5000);
    }
    const command = c.script ?? [`${here}/../node_modules/@playwright/test/cli.js`, "test", ...(c.config ? ["-c", c.config] : []), `/${c.journey}-`];
    const code = await new Promise<number | null>((ok) => spawn(process.execPath, command, { cwd: `${here}/..`, env, stdio: ["ignore", log, log] }).once("exit", ok));
    const down = await stopped(at(0));
    if (down) return `left stopped: ${down}`;
    const left = (await (await fetch(`${at(0)}/__left`)).json()) as string[];
    if (left.length) return `left ${left.length} uploads unfinished: ${left[0]}, …`;
    const text = readFileSync(`${here}/../${folder}/log.txt`, "utf8");
    if (!c.broken || c.fine) return code === 0 && (!c.says || c.says.test(text)) ? null : `failed, or said nothing: ${folder}/log.txt`;
    if (code === 0) return "passed, though it is broken";
    // Only the first thing that went wrong counts: what follows from it isn't why.
    const first = c.script ? text : text.slice(text.search(/^\s*(Test timeout|\w*Error:)/m)).slice(0, 1500);
    return c.says!.test(first) ? null : `failed, but for another reason: ${folder}/log.txt`;
  } finally {
    fake.kill();
  }
}

const results: [string, string][] = [];
const work = async (port: number) => {
  for (let c = chosen.shift(); c; c = chosen.shift()) {
    const began = Date.now();
    const wrong = await run(c, port).catch((e) => e.message);
    results.push([nameOf(c), wrong ?? "ok"]);
    console.log(`${wrong ? "WRONG" : "ok   "} ${nameOf(c)}${c.broken && !c.fine ? " is noticed" : " passes"} (${Math.round((Date.now() - began) / 1000)} s)${wrong ? `: ${wrong}` : ""}`);
  }
};
await Promise.all(Array.from({ length: Number(process.env.QA_AT_ONCE ?? 2) }, (_, i) => work(PORTS + i)));
const wrong = results.filter(([, r]) => r !== "ok");
console.log(`${results.length - wrong.length} of ${results.length} as they should be`);
process.exit(wrong.length || !results.length ? 1 : 0);
