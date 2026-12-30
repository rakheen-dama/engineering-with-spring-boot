import { defineConfig } from "@playwright/test";
import base from "../playwright.config";

// What QA explores with a browser, on the running app: not of ACCEPTANCE.md. Playwright reads paths from this folder.
const reports = `../${base.metadata!.reports}`;
export default defineConfig({
  ...base,
  testDir: ".",
  globalSetup: "../support/ready.ts",
  timeout: 15 * 60_000,
  outputDir: `${reports}/artifacts`,
  reporter: [["list"], ["html", { outputFolder: `${reports}/html`, open: "never" }], ["json", { outputFile: `${reports}/results.json` }]],
});
