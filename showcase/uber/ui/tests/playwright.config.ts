import { defineConfig } from "@playwright/test";

// The built page in Google Chrome, against the mock (dev/mock.ts), under the gateway's content policy. Each test has a mock of
// its own on a free port. `npm run build` first.
export default defineConfig({
  testDir: "./browser",
  globalSetup: "./setup.ts",
  outputDir: "../test-results",
  workers: 3,
  fullyParallel: true,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [["list"]],
  use: {
    channel: "chrome", // the installed one, as in the other showcase apps
    viewport: { width: 390, height: 844 },
    screenshot: "only-on-failure",
    locale: "en-GB",
  },
});
