import { defineConfig } from "@playwright/test";
import { BASE_URL } from "./support/env";
import { CHROME } from "./support/chrome";

//   BASE_URL    the app's entry point (http://localhost:31100)
//   QA_PROJECT  its compose project (showcase-instagram)
//   QA_RUN      the report folder's name (default <date>-local); reports go to reports/<QA_RUN>/
const reports = `reports/${process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-local`}`;

export default defineConfig({
  testDir: "./journeys",
  globalSetup: "./support/ready.ts",
  metadata: { reports },
  fullyParallel: false,
  workers: 1, // journeys share one running app and stop parts of it
  retries: 0, // a flaky journey is a finding, not something to retry away
  timeout: 8 * 60_000,
  expect: { timeout: 10_000 },
  outputDir: `${reports}/artifacts`,
  reporter: [
    ["list"],
    ["html", { outputFolder: `${reports}/html`, open: "never" }],
    ["json", { outputFile: `${reports}/results.json` }],
  ],
  // Every person is a context of their own, with a video and a picture at the end: support/fixtures.ts makes them.
  // A trace holds the addresses parts were sent to, which are permissions for an hour: don't pass one on before that.
  use: { baseURL: BASE_URL, trace: "retain-on-failure", channel: CHROME.channel, launchOptions: { args: CHROME.args } },
});
