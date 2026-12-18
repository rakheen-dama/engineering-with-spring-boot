// Exploratory check (not a journey): every screen loads with no console error (CSP violations included), the log tail
// streams, and leaving it kills its `docker compose logs -f` (the heartbeat notices a gone viewer within 15 s).
// Needs the dashboard up and webhooks running locally:  node exploratory/console-and-log-tail.mjs
import { execFileSync } from "node:child_process";
import { chromium } from "@playwright/test";

const BASE = process.env.BASE_URL ?? "http://127.0.0.1:31000";
const tails = () => {
  try {
    return execFileSync("pgrep", ["-f", "compose -p showcase-webhooks logs -f"], { encoding: "utf8" }).trim().split("\n").filter(Boolean);
  } catch {
    return [];
  }
};

// The Start click below must only open the confirm dialog: without webhooks running locally it would really start it
// on k3d. So the precondition is checked first, and the script refuses without it.
const projects = JSON.parse(execFileSync("docker", ["compose", "ls", "--format", "json"], { encoding: "utf8" }));
if (!projects.some((p) => p.Name === "showcase-webhooks" && p.Status.includes("running"))) {
  console.error("webhooks must be running locally first: showcase/webhooks/run.sh up");
  process.exit(2);
}

const browser = await chromium.launch();
const page = await browser.newPage();
const problems = [];
// webhooks' QA reports are git-ignored, so "no local QA report" (404 on /qa/latest) is an expected answer
page.on("response", (r) => { if (r.status() >= 400 && !r.url().endsWith("/qa/latest")) problems.push(`${r.status()} ${r.url()}`); });
page.on("console", (m) => { if ((m.type() === "error" || m.type() === "warning") && !m.text().includes("404")) problems.push(`${m.type()}: ${m.text()}`); });
page.on("pageerror", (e) => problems.push(`pageerror: ${e.message}`));

for (const hash of ["#/", "#/docs/webhooks/README", "#/docs/webhooks/DEPLOYMENT", "#/docs/webhooks/QA", "#/qa/webhooks"]) {
  await page.goto(`${BASE}/${hash}`);
  await page.waitForTimeout(1500);
}
await page.goto(`${BASE}/#/`);
if ((await page.getByTestId("action-row").count()) > 0) {      // actions are kept in memory only (a restart clears them)
  await page.getByTestId("action-row").first().click();
  await page.getByTestId("action-drawer").waitFor();
  await page.waitForTimeout(1000);
  await page.getByTestId("action-close").click();
}
await page.getByTestId("start-k3d-webhooks").click();           // webhooks runs locally: the confirm dialog opens
await page.getByTestId("confirm-dialog").waitFor();
await page.getByTestId("confirm-cancel").click();

await page.goto(`${BASE}/#/logs/webhooks/local`);
await page.getByTestId("logs-output").filter({ hasText: "gateway" }).waitFor({ timeout: 20_000 });
const during = tails().length;
await page.goto(`${BASE}/#/`);
let after = during;
for (let i = 0; i < 20 && after > 0; i++) {
  await page.waitForTimeout(1000);
  after = tails().length;
}
await browser.close();

console.log(JSON.stringify({ consoleProblems: problems, logTailsWhileOpen: during, logTailsAfterLeaving: after }, null, 2));
// one tail is two processes: the docker CLI and its compose plugin
process.exit(problems.length === 0 && during > 0 && after === 0 ? 0 : 1);
