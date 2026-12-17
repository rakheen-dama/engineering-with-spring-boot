import { defineConfig, devices } from "@playwright/test";

// The dashboard's journeys (ACCEPTANCE.md, D1-D6). They drive the real machine: webhooks starts locally and on k3d.
//   BASE_URL    the dashboard (default http://127.0.0.1:31000)
//   QA_RUN      the report folder's name (default <date>-local); reports go to reports/<QA_RUN>/
const env = process.env.QA_ENV ?? "local";
const run = process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-${env}`;
const reports = `reports/${run}`;

export default defineConfig({
  testDir: "./journeys",
  fullyParallel: false,
  workers: 1, // journeys share one running app and may stop parts of it
  retries: 0, // a flaky journey is a finding, not something to retry away
  timeout: 20 * 60_000, // D2 waits up to 10 min for k3d, plus its preconditions
  expect: { timeout: 10_000 },
  outputDir: `${reports}/artifacts`,
  reporter: [
    ["list"],
    ["html", { outputFolder: `${reports}/html`, open: "never" }],
    ["json", { outputFile: `${reports}/results.json` }],
  ],
  use: {
    baseURL: process.env.BASE_URL ?? "http://127.0.0.1:31000",
    trace: "retain-on-failure",
    screenshot: "on",
    video: "on",
    viewport: { width: 1440, height: 900 },
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } } }],
});
