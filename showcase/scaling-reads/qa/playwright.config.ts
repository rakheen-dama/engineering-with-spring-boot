import { defineConfig, devices } from "@playwright/test";
import { BASE_URL, K3D } from "./support/env";

// The same journeys run on compose and on k3d: everything environment-specific comes from the environment.
//   QA_ENV      local (compose, the default) | k3d (../deploy/k3d.sh): where things are broken from outside, support/stack.ts
//   BASE_URL    the app's entry point (http://127.0.0.1:31100, on k3d http://scaling-reads.localhost:38080)
//   QA_RUN      the report folder's name (default <date>-<QA_ENV>); reports go to reports/<QA_RUN>/
const reports = `reports/${process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-${K3D ? "k3d" : "local"}`}`;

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
