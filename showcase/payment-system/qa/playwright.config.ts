import { defineConfig, devices } from "@playwright/test";
import { BASE_URL } from "./support/env";

// The same journeys run locally and on k3d: everything environment-specific comes from the environment.
//   BASE_URL    the app's entry point (local: http://localhost:31100; k3d: http://<id>.localhost:38080)
//   JAEGER_URL  its trace viewer, for the observer's links
//   QA_ENV      local | k3d (where failures are injected: docker or kubectl; see support/infra.ts)
//   QA_RUN      the report folder's name (default <date>-<env>); reports go to reports/<QA_RUN>/
const env = process.env.QA_ENV ?? "local";
const run = process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-${env}`;
const reports = `reports/${run}`;

export default defineConfig({
  testDir: "./journeys",
  fullyParallel: false,
  workers: 1, // journeys share one running app and may stop parts of it
  retries: 0, // a flaky journey is a finding, not something to retry away
  timeout: 5 * 60_000,
  expect: { timeout: 10_000 },
  outputDir: `${reports}/artifacts`,
  reporter: [
    ["list"],
    ["html", { outputFolder: `${reports}/html`, open: "never" }],
    ["json", { outputFile: `${reports}/results.json` }],
  ],
  use: {
    baseURL: BASE_URL,
    trace: "retain-on-failure",
    screenshot: "on",
    video: "on",
    viewport: { width: 1440, height: 900 },
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } } }],
});
