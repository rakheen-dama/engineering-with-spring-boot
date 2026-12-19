import { defineConfig } from "@playwright/test";
import journeys from "../playwright.config";

// QA's own tries at the page, on the running app: npx playwright test -c exploratory
const reports = `${journeys.metadata!.reports}-page`;
export default defineConfig({
  ...journeys,
  testDir: ".",
  globalSetup: "../support/ready.ts",
  metadata: { reports },
  outputDir: `../${reports}/artifacts`,
  reporter: [["list"], ["json", { outputFile: `../${reports}/results.json` }]],
});
