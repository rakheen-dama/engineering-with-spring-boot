import { defineConfig } from "@playwright/test";

// The journeys' support code, as far as it can run without the app:
//   npx playwright test -c checks/playwright.config.ts
export default defineConfig({
  testDir: ".",
  workers: 1,
  retries: 0,
  timeout: 30_000,
  outputDir: "../test-results/checks",
  reporter: "list",
  webServer: { command: "node ../../ui/dev/mock-server.ts 31191", url: "http://127.0.0.1:31191/api/meta", reuseExistingServer: false },
});
