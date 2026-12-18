import { defineConfig, devices } from "@playwright/test";

// The support code against real things, without Benchreel: see ../README.md. `npm run checks`
export default defineConfig({
  testDir: ".",
  workers: 1,
  retries: 0,
  timeout: 3 * 60_000,
  outputDir: "../test-results/checks",
  reporter: [["list"]],
  projects: [{ name: "chrome", use: { ...devices["Desktop Chrome"], channel: "chrome" } }],
});
