import { defineConfig } from "@playwright/test";
import { K3D } from "./support/env";

//   QA_ENV      local (compose, the default) | k3d (../deploy/k3d.sh): where things are broken from outside, support/stack.ts
//   BASE_URL    the app's entry point (http://localhost:31100, on k3d http://strava.localhost:38080)
//   QA_PROJECT  its compose project, or its namespace (showcase-strava)
//   QA_RUN      the report folder's name (default <date>-<QA_ENV>); reports go to reports/<QA_RUN>/
const reports = `reports/${process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-${K3D ? "k3d" : "local"}`}`;

export default defineConfig({
  testDir: "./journeys",
  globalSetup: "./support/ready.ts",
  metadata: { reports },
  fullyParallel: false,
  workers: 1, // journeys share one running app and stop parts of it
  retries: 0, // a flaky journey is a finding, not something to retry away
  timeout: 5 * 60_000, // J5 and J7 set a longer one
  expect: { timeout: 10_000 },
  outputDir: `${reports}/artifacts`,
  reporter: [
    ["list"],
    ["html", { outputFolder: `${reports}/html`, open: "never" }],
    ["json", { outputFile: `${reports}/results.json` }],
  ],
  // Every device is a context of its own, with its video and a picture at the end: support/fixtures.ts makes them.
  use: { trace: "retain-on-failure" },
});
