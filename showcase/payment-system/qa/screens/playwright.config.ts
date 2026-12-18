import { defineConfig, devices } from "@playwright/test";

// The dashboard's screens on their own, without the app: the built UI (ui/dist) with canned answers behind it
// (ui/dev/mock-server.ts). Build the UI first:
//   (cd ../ui && npm ci && npm run build) && npx playwright test -c screens/playwright.config.ts
export default defineConfig({
  testDir: ".",
  workers: 1, // one mock, with one memory
  retries: 0,
  timeout: 30_000,
  expect: { timeout: 5_000 },
  outputDir: "../test-results/screens",
  reporter: "list",
  use: { baseURL: "http://localhost:31191", screenshot: "only-on-failure", viewport: { width: 1440, height: 900 } },
  webServer: { command: "node ../../ui/dev/mock-server.ts 31191", url: "http://127.0.0.1:31191/api/meta", reuseExistingServer: false },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } } }],
});
