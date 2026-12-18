import { defineConfig } from "@playwright/test";

// The same journeys run locally and on k3d: everything environment-specific comes from the environment.
//   BASE_URL    the app's entry point (local: http://localhost:31100; k3d: http://<id>.localhost:38080)
//   EDGE_URL, DOOR_URL, QA_PROJECT    see support/env.ts
//   QA_ENV      local | k3d (where failures are injected: docker or kubectl; see support/infra.ts)
//   QA_RUN      the report folder's name (default <date>-<env>); reports go to reports/<QA_RUN>/
const env = process.env.QA_ENV ?? "local";
const run = process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-${env}`;
const reports = `reports/${run}`;

export default defineConfig({
  testDir: "./journeys",
  globalSetup: "./support/ready.ts",
  metadata: { reports },
  fullyParallel: false,
  workers: 1, // journeys share one running app and may stop parts of it
  retries: 0, // a flaky journey is a finding, not something to retry away
  timeout: 5 * 60_000, // J4 to J7 set a longer one
  expect: { timeout: 10_000 },
  outputDir: `${reports}/artifacts`,
  reporter: [
    ["list"],
    ["html", { outputFolder: `${reports}/html`, open: "never" }],
    ["json", { outputFile: `${reports}/results.json` }],
  ],
  // Every device is a Google Chrome of its own, with its video and a picture at the end: support/fixtures.ts starts them.
  use: { trace: "retain-on-failure" },
});
