import { defineConfig } from "@playwright/test";

// The built page in Google Chrome, against the mock (dev/mock.ts), under the content policy the contracts ask the gateway for. Each test
// has a mock of its own on free ports. `npm run build` first.
export default defineConfig({
  testDir: "./browser",
  globalSetup: "./setup.ts",
  outputDir: "../test-results",
  workers: 2,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [["list"]],
  use: {
    channel: "chrome", // Playwright's own Chromium has no H.264 and no AAC
    launchOptions: { args: ["--disable-audio-output", "--mute-audio"] },
    viewport: { width: 390, height: 844 },
    locale: "en-GB",
    screenshot: "only-on-failure",
  },
});
