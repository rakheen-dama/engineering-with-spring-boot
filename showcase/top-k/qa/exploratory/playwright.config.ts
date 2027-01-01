import { defineConfig } from "@playwright/test";
import base from "../playwright.config";

// What QA explores with a browser, on the running app: not of ACCEPTANCE.md. Playwright reads paths from this folder.
//   QA_RUN=<report folder> npx playwright test -c exploratory/playwright.config.ts qa-pages [--repeat-each 2]
const reports = `../${base.metadata!.reports}`;
export default defineConfig({
  ...base,
  testDir: ".",
  globalSetup: "../support/ready.ts",
  timeout: 15 * 60_000,
  outputDir: `${reports}/artifacts`,
  reporter: [["list"], ["json", { outputFile: `${reports}/results.json` }]],
});
