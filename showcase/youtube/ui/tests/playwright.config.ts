import { defineConfig } from "@playwright/test";

// The built page in Google Chrome, against the mock (dev/mock.ts), under a copy of the gateway's content policy. Each test
// has a mock of its own on free ports. `npm run build` first.
export default defineConfig({
  testDir: "./browser",
  globalSetup: "./setup.ts",
  outputDir: "../test-results",
  workers: 3,
  retries: 0,
  timeout: 90_000,
  expect: { timeout: 10_000 },
  reporter: [["list"]],
  use: {
    channel: "chrome", // Playwright's own Chromium has no H.264 and no AAC
    launchOptions: { args: ["--disable-audio-output", "--mute-audio"] },
    viewport: { width: 1280, height: 860 },
    reducedMotion: "reduce",
    screenshot: "only-on-failure",
  },
});
