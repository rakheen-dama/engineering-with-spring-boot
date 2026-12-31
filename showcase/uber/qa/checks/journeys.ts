// The journeys against the fake Kerbline: whole, each must pass; with one thing broken, the journey that is about it must fail, and for that
// reason. Shows that a journey can fail. Says nothing about the app.
//   node checks/journeys.ts [part of a case's name …]      QA_AT_ONCE=4
//   node checks/journeys.ts --ui [part of a case's name …]
// --ui: the real page (../ui/dist, built before) on the fake's API, instead of the fake's own page: do the names of the page and of the journeys fit?
// Then the whole ones that have a page, unless names are given; what is broken in the fake's own page isn't broken there.
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, openSync, readFileSync } from "node:fs";

interface Case {
  journey: string;
  broken?: string;
  /** It isn't broken for this one: it must pass all the same. */
  fine?: boolean;
  /** What its failure must say. */
  says?: RegExp;
  config?: string;
  /** One of the scripts instead of a journey: without a page, but for the hidden tab. */
  script?: string[];
}
const explore = "exploratory/playwright.config.ts";
const cases: Case[] = [
  ...["j0", "j1", "j2", "j3", "j4", "j5", "j6", "j7", "j8"].map((journey) => ({ journey })),
  { journey: "j1", broken: "slow-offer", says: /Dee sees the offer within 6 s/ },
  { journey: "j1", broken: "slow-offer,slow-answer", says: /Dee sees the offer within 6 s/ },
  { journey: "j1", broken: "row-late", says: /Dee sees the offer within 6 s: offers has it too/ },
  { journey: "j1", broken: "slow-polls", says: /Ada is matched within 4 s/ },
  { journey: "j1", broken: "wrong-plate", says: /within 4 s Ada sees Dee's name, car and plate/ },
  { journey: "j1", broken: "car-stands", says: /the car on Ada's map moves towards the pickup/ },
  { journey: "j1", broken: "car-wrong-way", says: /the car on Ada's map moves towards the pickup/ },
  { journey: "j1", broken: "other-price", says: /sees the price Ada was told/ },
  { journey: "j1", broken: "never-free", says: /Dee is asked again/ },
  { journey: "j1", broken: "crashes-quietly", says: /no container ends by itself: \S+-matching-service-1 crashed and came back/ },
  { journey: "j1", broken: "kafka-unhealthy", says: /setup: not within .* \S+-kafka-1 is running, unhealthy/ },
  { journey: "j2", broken: "no-retry", says: /a ride is on the screen/ },
  { journey: "j2", broken: "doubles-ride", says: /one ride/ },
  { journey: "j2", broken: "race-doubles", says: /one 201 and nine 200/ },
  { journey: "j2", broken: "two-rides", says: /409 ride-active/ },
  { journey: "j2", broken: "tab-says-nothing", says: /the tab shows the ride that is there/ },
  { journey: "j2", broken: "forgets-ride", says: /the ride is still there/ },
  { journey: "j3", broken: "two-at-once", says: /never two at once/ },
  { journey: "j3", broken: "other-order", says: /aren't asked in that order, but: finn/ },
  { journey: "j3", broken: "slow-search", says: /Ada is matched within 30 s/ },
  { journey: "j3", broken: "no-rest", says: /Eli isn't|Dee sees the offer|dee is asked/i },
  { journey: "j3", broken: "rest-is-last", says: /Eli isn't asked, not even last/ },
  { journey: "j3", broken: "back-does-nothing", says: /Eli doesn't rest any more/ },
  { journey: "j3", broken: "no-end", says: /is WITHDRAWN and has no answered_at/ },
  { journey: "j4", broken: "offer-stays", says: /the offer leaves Dee's screen within 4 s/ },
  { journey: "j4", broken: "rests-withdrawn", says: /Dee is asked for Ben/ },
  { journey: "j4", broken: "late-yes", says: /too late/ },
  { journey: "j4", broken: "too-late-unsaid", says: /Dee reads that it was too late/ },
  { journey: "j4", broken: "cancel-unsaid", says: /Dee is told within 4 s/ },
  { journey: "j4", broken: "never-free", says: /the next request reaches Dee/ },
  { journey: "j4", broken: "both-win", says: /exactly one wins, time \d+: Dee 200 , Ada 200/ },
  { journey: "j4", broken: "stranger-reads", says: /Ben may not read it, as it is/ },
  { journey: "j4", broken: "forged-header", says: /Ben may not read it, with a forged X-User-Id/ },
  { journey: "j4", broken: "stranger-changes", says: /the ride's row hasn't changed after "finish"/ },
  { journey: "j5", broken: "asks-again", says: /Eli isn't asked twice/ },
  { journey: "j5", broken: "search-lost", says: /Dee sees the offer|Ada is matched before the ride's minute is over/ },
  { journey: "j5", broken: "never-closes", says: /within 65 s Ben reads that nobody was found/ },
  { journey: "j5", broken: "old-ride", says: /nobody was offered the old ride/ },
  { journey: "j5", broken: "deaf", says: /a new request reaches a driver within 6 s/ },
  { journey: "j6", broken: "pickup-needs-redis", says: /the pickup works/ },
  { journey: "j6", broken: "car-unsaid", says: /it doesn't know where the car is/ },
  { journey: "j6", broken: "redis-slow", says: /Ada is matched within 20 s of the start/ },
  { journey: "j7", broken: "price-anyway", says: /Ada reads that there is no price/ },
  { journey: "j7", broken: "maps-unsaid", says: /Ada reads that there is no price/ },
  { journey: "j7", broken: "rides-need-maps", says: /Ben's ride can be picked up/ },
  { journey: "j7", broken: "maps-remembered", says: /a price is on the screen/ },
  { journey: "j7", broken: "push-rests", says: /Dee was never put to rest/ },
  { journey: "j7", broken: "push-slow", says: /Ada is matched within 12 s of that/ },
  { journey: "j8", broken: "one-unsettled", says: /every rider has heard how it ended/ },
  { journey: "j8", broken: "settled-late", says: /within 65 s/ },
  { journey: "j8", broken: "trickle", says: /requested at the same moment: all within 3 s/ },
  { journey: "j8", broken: "few", says: /at least 90 are matched/ },
  { journey: "j8", broken: "driver-two-rides", says: /no driver had two rides at once/ },
  { journey: "j8", broken: "driver-two-offers", says: /no driver had two offers open at once/ },
  { journey: "j8", broken: "concert-two-offers", says: /no ride had two offers open at once/ },
  { journey: "burst", script: ["load/burst.ts", "20,60"] },
  { journey: "burst", script: ["load/burst.ts", "60"], broken: "driver-two-offers", says: /WRONG 60 riders: never two at once: driver sim-/ },
  { journey: "burst", script: ["load/burst.ts", "20", "150", "20", "matching-service", "3"], broken: "wrong-project", says: /^setup: Project showcase-other isn't whole[^\n]*\s*$/ },
  { journey: "postgres-away", script: ["exploratory/postgres-away.ts"] },
  { journey: "postgres-away", script: ["exploratory/postgres-away.ts"], broken: "says-500", says: /WRONG a price: 503 database-unavailable: 500/ },
  { journey: "kafka-away", script: ["exploratory/kafka-away.ts"] },
  { journey: "kafka-away", script: ["exploratory/kafka-away.ts"], broken: "needs-kafka", says: /WRONG the script came to its end: ada: POST \/api\/rides -> 503/ },
  { journey: "temporal-away", script: ["exploratory/temporal-away.ts"] },
  { journey: "temporal-away", script: ["exploratory/temporal-away.ts"], broken: "old-ride", says: /WRONG nobody was offered Ben's old ride/ },
  { journey: "one-redis-away", script: ["exploratory/one-redis-away.ts"] },
  { journey: "one-redis-away", script: ["exploratory/one-redis-away.ts"], broken: "hides-outage", says: /WRONG Eli's \(his own server\) pings say 503/ },
  { journey: "matching-crash", script: ["exploratory/matching-crash.ts"] },
  { journey: "matching-crash", script: ["exploratory/matching-crash.ts", "1"], broken: "long-session", says: /WRONG time 1: a request at the moment of the crash reaches a driver within 13 s: 4\d/ },
  { journey: "copies", script: ["exploratory/copies.ts", "30"] },
  { journey: "hidden-tab", script: ["exploratory/hidden-tab.ts"] },
  { journey: "hidden-tab", script: ["exploratory/hidden-tab.ts"], broken: "phone-in-page", says: /WRONG hidden for 75 s, Dee is found all the time/ },
  { journey: "down-up", config: explore },
  { journey: "down-up", config: explore, broken: "outage-unsaid", says: /Ada reads that Kerbline isn't answering/ }, // and leaves everything running
  { journey: "down-up", config: explore, broken: "search-lost", fine: true }, // then ride-service closes the ride after its minute
  { journey: "down-up", config: explore, broken: "search-lost,never-closes", says: /Ada's search is over/ },
  { journey: "down-up", config: explore, broken: "long-session", says: /within 13 s/ },
];
const nameOf = (c: Case) => `${c.journey} ${c.broken ?? "whole"}`;
const here = import.meta.dirname;
const PORTS = Number(process.env.QA_PORTS ?? 31390);
const UI = process.argv[2] === "--ui" ? `${here}/../../ui/dist` : undefined;
const wanted = process.argv.slice(UI ? 3 : 2);
const chosen = cases.filter((c) => (wanted.length ? wanted.some((w) => nameOf(c).includes(w)) : !UI || (!c.broken && (!c.script || c.journey === "hidden-tab"))));
if (UI && !existsSync(`${UI}/index.html`)) throw new Error("setup: ../ui/dist isn't there: build the page first");

const ask = async (url: string, args: string[]) => (await (await fetch(`${url}/__docker`, { method: "POST", body: JSON.stringify({ args, input: "" }) })).json()).out as string;
/** The fake's containers that are down: whatever became of a journey, it has started them again. */
async function stopped(url: string): Promise<string> {
  const names = (await ask(url, ["ps", "-a", "--filter", "label=com.docker.compose.project=showcase-uber"])).split("\n");
  const found = [];
  for (const name of names) if ((await ask(url, ["inspect", "-f", "{{.State.Running}}", name])) !== "true") found.push(name);
  return found.join(", ");
}

async function run(c: Case, port: number): Promise<string | null> {
  const BASE_URL = `http://localhost:${port}`;
  const folder = `reports/checks/${UI ? "ui-" : ""}${nameOf(c).replace(" ", "-")}`;
  mkdirSync(`${here}/../${folder}`, { recursive: true });
  const env = { ...process.env, BASE_URL, QA_RUN: folder.replace("reports/", ""), QA_PROJECT: "showcase-uber", QA_RUN_SH: `${here}/fake/path/run.sh`, PATH: `${here}/fake/path:${process.env.PATH}`, FORCE_COLOR: "0", ...(UI ? { QA_UI: UI } : {}) };
  const log = openSync(`${here}/../${folder}/log.txt`, "w");
  const fake = spawn(process.execPath, [`${here}/fake/app.ts`, String(port), c.broken === "wrong-project" ? "" : (c.broken ?? "")], { env, stdio: ["ignore", "pipe", log] });
  try {
    await new Promise<void>((ok, no) => {
      fake.stdout!.once("data", () => ok());
      fake.once("exit", (code) => no(new Error(`the fake ended with ${code}: see ${folder}/log.txt`)));
    });
    const command = c.script ?? [`${here}/../node_modules/@playwright/test/cli.js`, "test", ...(c.config ? ["-c", c.config] : []), c.journey];
    const code = await new Promise<number | null>((ok) => spawn(process.execPath, command, { cwd: `${here}/..`, env: c.broken === "wrong-project" ? { ...env, QA_PROJECT: "showcase-other" } : env, stdio: ["ignore", log, log] }).once("exit", ok));
    const down = await stopped(BASE_URL);
    if (down) return `left stopped: ${down}`;
    const text = readFileSync(`${here}/../${folder}/log.txt`, "utf8");
    if (!c.broken || c.fine) return code === 0 ? null : `failed: ${folder}/log.txt`;
    if (code === 0) return "passed, though it is broken";
    // Only the first thing that went wrong counts: what follows from it isn't why.
    const first = c.script ? text : text.slice(text.search(/^\s+(Test timeout|(\w*Error|Error):)/m)).slice(0, 1500);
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
await Promise.all(Array.from({ length: Number(process.env.QA_AT_ONCE ?? 4) }, (_, i) => work(PORTS + i)));
const wrong = results.filter(([, r]) => r !== "ok");
console.log(`${results.length - wrong.length} of ${results.length} as they should be`);
process.exit(wrong.length ? 1 : 0);
