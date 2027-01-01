// The journeys against the fake Dueslip: whole, each must pass; with one thing broken, the journey that is about it must fail, and for that
// reason, and leave nothing stopped. Shows that a journey can fail. Says nothing about the app.
//   node checks/journeys.ts [part of a case's name …]      QA_AT_ONCE=3
//   node checks/journeys.ts --list
//   node checks/journeys.ts --ui [part of a case's name …]
// --ui: the real page (../ui/dist, built before) on the fake's API, instead of the fake's own page: do the names of the page and of the journeys fit?
// Then the whole ones that have a page, unless names are given; what is broken in the fake's own page isn't broken there.
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, openSync, readFileSync } from "node:fs";
import { cases, type Case } from "./cases.ts";

const nameOf = (c: Case) => `${c.journey} ${c.broken ?? "whole"}`;
const here = import.meta.dirname;
const PORTS = Number(process.env.QA_PORTS ?? 31390);
const UI = process.argv[2] === "--ui" ? `${here}/../../ui/dist` : undefined;
const LIST = process.argv[2] === "--list";
const wanted = process.argv.slice(UI || LIST ? 3 : 2);
const chosen = cases.filter((c) => (wanted.length ? wanted.some((w) => (c.asked ? w.startsWith(c.journey) : nameOf(c).includes(w))) : !c.asked && (!UI || (!c.broken && !c.script))));
if (UI && !existsSync(`${UI}/index.html`)) throw new Error("setup: ../ui/dist isn't there: build the page first");
if (LIST) {
  for (const c of chosen) console.log(nameOf(c));
  process.exit();
}

const ask = async (url: string, args: string[]) => (await (await fetch(`${url}/__docker`, { method: "POST", body: JSON.stringify({ args, input: "" }) })).json()).out as string;
/** The fake's containers that are down or frozen: whatever became of a journey, it has started them again. */
async function stopped(url: string): Promise<string> {
  const names = (await ask(url, ["ps", "-a", "--filter", "label=com.docker.compose.project=showcase-top-k"])).split("\n");
  return (await ask(url, ["inspect", "-f", "{{.Name}} {{.State.Status}}", ...names])).split("\n").map((l) => l.split("\t")).filter(([, status]) => status !== "running").map(([name]) => name).join(", ");
}

async function run(c: Case, port: number): Promise<string | null> {
  const BASE_URL = `http://127.0.0.1:${port}`;
  const folder = `reports/checks/${UI ? "ui-" : ""}${nameOf(c).replaceAll(/[ ,]/g, "-")}`;
  mkdirSync(`${here}/../${folder}`, { recursive: true });
  const env = {
    ...process.env, BASE_URL, QA_RUN: folder.replace("reports/", ""), QA_PROJECT: "showcase-top-k", QA_RUN_SH: `${here}/fake/path/run.sh`, DESK_PASS_KEY: "test-key-0123456789abcdef0123456789abcdef",
    PATH: `${here}/fake/path:${process.env.PATH}`, FORCE_COLOR: "0", ...(UI ? { QA_UI: UI } : {}), ...c.env?.(),
  };
  const log = openSync(`${here}/../${folder}/log.txt`, "w");
  const fake = spawn(process.execPath, [`${here}/fake/app.ts`, String(port), c.broken === "wrong-project" ? "" : (c.broken ?? "")], { env, stdio: ["ignore", "pipe", log] });
  try {
    await new Promise<void>((ok, no) => {
      fake.stdout!.once("data", () => ok());
      fake.once("exit", (code) => no(new Error(`the fake ended with ${code}: see ${folder}/log.txt`)));
    });
    for (let up = false; !up; await new Promise((r) => setTimeout(r, 200))) up = (await (await fetch(`${BASE_URL}/api/system/health`)).json()).status === "UP";
    const command = c.script ?? [`${here}/../node_modules/@playwright/test/cli.js`, "test", c.journey];
    const code = await new Promise<number | null>((ok) => spawn(process.execPath, command, { cwd: `${here}/..`, env: c.broken === "wrong-project" ? { ...env, QA_PROJECT: "showcase-other" } : env, stdio: ["ignore", log, log] }).once("exit", ok));
    const down = await stopped(BASE_URL);
    if (down) return `left stopped: ${down}`;
    const text = readFileSync(`${here}/../${folder}/log.txt`, "utf8");
    const unwanted = c.never?.exec(text)?.[0];
    if (unwanted) return `wrote "${unwanted}": ${folder}/log.txt`;
    if (!c.broken || c.fine) return code !== 0 ? `failed: ${folder}/log.txt` : c.says && !c.says.test(text) ? `passed, but didn't say what it should: ${folder}/log.txt` : null;
    if (code === 0) return "passed, though it is broken";
    // Only the first thing that went wrong counts: what follows from it isn't why.
    const first = c.script ? text : text.slice(text.search(/^\s*(Test timeout|(\w*Error|Error):)/m)).slice(0, 1800);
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
await Promise.all(Array.from({ length: Number(process.env.QA_AT_ONCE ?? 3) }, (_, i) => work(PORTS + i)));
const wrong = results.filter(([, r]) => r !== "ok");
console.log(`${results.length - wrong.length} of ${results.length} as they should be`);
process.exit(wrong.length || !results.length ? 1 : 0);
