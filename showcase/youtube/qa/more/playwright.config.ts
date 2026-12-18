import { defineConfig } from "@playwright/test";
import journeys from "../playwright.config";

// Like the journeys, on the same running app, but not of ACCEPTANCE.md: what reviews asked about. `npm run more`.
const reports = `${journeys.metadata!.reports}-more`;
export default defineConfig({
  ...journeys,
  testDir: ".",
  globalSetup: "../support/ready.ts",
  metadata: { reports },
  outputDir: `../${reports}/artifacts`,
  reporter: [["list"], ["json", { outputFile: `../${reports}/results.json` }]],
});
