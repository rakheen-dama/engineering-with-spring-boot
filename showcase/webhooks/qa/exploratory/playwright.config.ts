import { defineConfig, devices } from "@playwright/test";

// Exploratory UI checks from a QA run: npx playwright test -c exploratory (from qa/). Not acceptance journeys.
const run = process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-local`;
export default defineConfig({
  testDir: ".",
  workers: 1,
  retries: 0,
  timeout: 2 * 60_000,
  outputDir: `../reports/${run}/exploratory`,
  reporter: [["list"], ["json", { outputFile: `../reports/${run}/exploratory/results.json` }]],
  use: { baseURL: process.env.BASE_URL ?? "http://localhost:31100", screenshot: "on", trace: "retain-on-failure" },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } } }],
});
