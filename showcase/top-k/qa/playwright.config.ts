import { defineConfig } from "@playwright/test";
import { BASE_URL, K3D } from "./support/env.ts";

//   QA_ENV      local (compose, the default) | k3d (../deploy/k3d.sh up), where J3 and J5 to J8 are skipped (support/fixtures.ts)
//   BASE_URL    the app's entry point (http://127.0.0.1:31100, on k3d http://top-k.localhost:38080)
//   QA_PROJECT  its compose project (showcase-top-k)
//   QA_RUN      the report folder's name (default <date>-<env>); reports go to reports/<QA_RUN>/
const reports = `reports/${process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-${K3D ? "k3d" : "local"}`}`;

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
  // Every page is a context of its own, with a video and a picture at the end: support/fixtures.ts makes them.
  use: { baseURL: BASE_URL, trace: "retain-on-failure" },
});
