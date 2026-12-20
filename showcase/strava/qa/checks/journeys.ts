// The journeys against the fake Fellmark: whole, each must pass; with one thing broken, the journey that is about it must fail, and for
// that reason. Shows that a journey can fail. Says nothing about the app.
//   node checks/journeys.ts [part of a case's name …]      QA_AT_ONCE=3
import { spawn } from "node:child_process";
import { mkdirSync, openSync, readFileSync } from "node:fs";
import { SERVICES } from "../support/stack.ts";

interface Case {
  journey: string;
  broken?: string;
  /** What its failure must say. */
  says?: RegExp;
  config?: string;
  /** One of the scripts instead of a journey: refused on another compose project, before it touches anything. */
  script?: string[];
}
const cases: Case[] = [
  ...["j1", "j2", "j3", "j4", "j5", "j6", "j7", "j8"].map((journey) => ({ journey })),
  { journey: "j1", broken: "pause-counts", says: /distance: \d+, should be/ },
  { journey: "j1", broken: "stranger-reads", says: /Expected: 404\s+Received: 200/ },
  { journey: "j1", broken: "loses-a-point", says: /lost #3/ },
  { journey: "j2", broken: "journal-30s", says: /positions are missing, not at most 5|missing from [\d.]+ s before the kill/ },
  { journey: "j2", broken: "forgets-after-crash", says: /what was found in the journal after the crash is still there/ },
  { journey: "j2", broken: "worker-keeps-nothing", says: /page\.goto: net::ERR_\w+ at / },
  { journey: "j3", broken: "counts-twice", says: /counted once|every saved activity is counted|the boards are right/ },
  { journey: "j3", broken: "saves-twice", says: /version/ },
  { journey: "j3", broken: "crashes-quietly", says: /no container ends by itself: showcase-strava-leaderboard-service-1 crashed and came back/ },
  { journey: "j3", broken: "kafka-unhealthy", says: /setup: not within .* showcase-strava-kafka-1 is running, unhealthy/ },
  { journey: "j4", broken: "marker-hangs", says: /the longest it stood still/ },
  { journey: "j4", broken: "marker-jumps", says: /the longest it stood still/ },
  { journey: "j4", broken: "seq-twice", says: /came more than once: \d+/ },
  { journey: "j4", broken: "seq-lost", says: /never came: 9/ },
  { journey: "j4", broken: "stranger-looks", says: /Cleo's polls have answered 404 all along/ },
  { journey: "j4", broken: "drops-the-hole", says: /the points of the hole arrive/ },
  { journey: "j4", broken: "no-signal-always", says: /and the page doesn't say otherwise/ },
  { journey: "j5", broken: "says-nothing", says: /friends-cant-see-you/ },
  { journey: "j5", broken: "partial-board", says: /from the first 200 on every board equals the sums/ },
  { journey: "j5", broken: "withdrawn-forgotten", says: /Dunja never can/ },
  { journey: "j5", broken: "notice-always", says: /while they can, it doesn't say that they can't/ },
  { journey: "j5", broken: "boards-flap", says: /from a board's first 200 on it is there/ },
  { journey: "j5", broken: "late-events", says: /30 s after the start every board equals the sums of what was saved/ },
  { journey: "j6", broken: "counts-twice", says: /counted once/ },
  { journey: "j6", broken: "board-forgets-deletes", says: /the boards are right/ },
  { journey: "j7", broken: "no-outline", says: /the outline that is drawn/ },
  { journey: "j7", broken: "outline-is-the-start", says: /the outline is the 64 points/ },
  { journey: "j7", broken: "archive-drops-others", says: /archived: the route of .*, as it was sent/ },
  { journey: "j7", broken: "archive-changes-a-point", says: /archived: the route of the ride, as it was sent/ },
  { journey: "j7", broken: "other-route-later", says: /the page has the points that were sent, again/ },
  { journey: "j7", broken: "month-stays", says: /no shard has the partition of/ },
  { journey: "j7", broken: "page-needs-storage", says: /Locator: +getByTestId\('route'\)/ },
  { journey: "j7", broken: "route-away-always", says: /nothing is said to be away/ },
  { journey: "j7", broken: "says-archive-always", says: /the recent one isn't said to be archived/ },
  { journey: "j8", broken: "anyone-writes", says: /not-yours/ },
  { journey: "j8", broken: "forged-header", says: /Ben's own feed/ },
  { journey: "j8", broken: "takes-disorder", says: /invalid-request/ },
  { journey: "j8", broken: "keeps-sending", says: /nothing more is sent for it/ },
  { journey: "j8", broken: "blank-refusal", says: /what the server answered/ },
  { journey: "j8", broken: "large-hangs", says: /after \d{4} ms, 0 resets before it/ },
  { journey: "two-tabs", config: "exploratory/playwright.config.ts" },
  { journey: "two-tabs", config: "exploratory/playwright.config.ts", broken: "no-lock", says: /Expected: "elsewhere"/ },
  ...[["load/crowd.ts", "2", "3"], ["exploratory/postgres-away.ts"]].map((script) => ({ journey: script[0].replace(/^.*\/|\.ts$/g, ""), broken: "wrong-project", script, says: /^setup: Project showcase-other isn't whole[^\n]*\s*$/ })),
];
const nameOf = (c: Case) => `${c.journey} ${c.broken ?? "whole"}`;
const here = import.meta.dirname;
const PORTS = Number(process.env.QA_PORTS ?? 31290);
const wanted = process.argv.slice(2);
const chosen = cases.filter((c) => !wanted.length || wanted.some((w) => nameOf(c).includes(w)));

/** The fake's containers that are down: whatever became of a journey, it has started them again. */
async function stopped(url: string): Promise<string> {
  const args = ["ps", "--filter", "label=com.docker.compose.project=showcase-strava"];
  const running = (await (await fetch(`${url}/__docker`, { method: "POST", body: JSON.stringify({ args, input: "" }) })).json()).out.split("\n");
  return SERVICES.filter((s) => !running.includes(s)).join(", ");
}

async function run(c: Case, port: number): Promise<string | null> {
  const BASE_URL = `http://localhost:${port}`;
  const folder = `reports/checks/${nameOf(c).replace(" ", "-")}`;
  mkdirSync(`${here}/../${folder}`, { recursive: true });
  const env = { ...process.env, BASE_URL, QA_RUN: folder.replace("reports/", ""), PATH: `${here}/fake/path:${process.env.PATH}`, FORCE_COLOR: "0" };
  const log = openSync(`${here}/../${folder}/log.txt`, "w");
  const fake = spawn(process.execPath, [`${here}/fake/app.ts`, String(port), c.broken ?? ""], { env, stdio: ["ignore", "pipe", log] });
  try {
    await new Promise<void>((ok, no) => {
      fake.stdout!.once("data", () => ok());
      fake.once("exit", (code) => no(new Error(`the fake ended with ${code}: see ${folder}/log.txt`)));
    });
    const command = c.script ?? [`${here}/../node_modules/@playwright/test/cli.js`, "test", ...(c.config ? ["-c", c.config] : []), c.journey];
    const code = await new Promise<number | null>((ok) => spawn(process.execPath, command, { cwd: `${here}/..`, env: c.script ? { ...env, QA_PROJECT: "showcase-other" } : env, stdio: ["ignore", log, log] }).once("exit", ok));
    const down = await stopped(BASE_URL);
    if (down) return `left stopped: ${down}`;
    const text = readFileSync(`${here}/../${folder}/log.txt`, "utf8");
    if (!c.broken) return code === 0 ? null : `failed: ${folder}/log.txt`;
    if (code === 0) return "passed, though it is broken";
    return c.says!.test(text) ? null : `failed, but for another reason: ${folder}/log.txt`;
  } finally {
    fake.kill();
  }
}

const results: [string, string][] = [];
const work = async (list: Case[], port: number) => {
  for (let c = list.shift(); c; c = list.shift()) {
    const began = Date.now();
    const wrong = await run(c, port).catch((e) => e.message);
    results.push([nameOf(c), wrong ?? "ok"]);
    console.log(`${wrong ? "WRONG" : "ok   "} ${nameOf(c)}${c.broken ? " is noticed" : " passes"} (${Math.round((Date.now() - began) / 1000)} s)${wrong ? `: ${wrong}` : ""}`);
  }
};
// These watch a marker by the second: nothing of ours beside them. The other J4s are about what came, not when.
const bySecond = (c: Case) => c.journey === "j4" && [undefined, "marker-hangs", "marker-jumps"].includes(c.broken);
const [alone, others] = [chosen.filter(bySecond), chosen.filter((c) => !bySecond(c))];
await Promise.all(Array.from({ length: Number(process.env.QA_AT_ONCE ?? 3) }, (_, i) => work(others, PORTS + i)));
await work(alone, PORTS);
const wrong = results.filter(([, r]) => r !== "ok");
console.log(`${results.length - wrong.length} of ${results.length} as they should be`);
process.exit(wrong.length ? 1 : 0);
