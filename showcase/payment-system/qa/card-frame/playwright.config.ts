import { defineConfig, devices } from "@playwright/test";

// The card fields on their own, without the app: two throwaway servers stand in for the gateway with the vault, and for a
// shop. Run it after changing card.html, card.js or their headers (ports 31100 and 31140 must be free):
//   npx playwright test -c card-frame/playwright.config.ts
export default defineConfig({
  testDir: ".",
  workers: 1,
  retries: 0,
  timeout: 20_000,
  outputDir: "../test-results/card-frame",
  reporter: "list",
  webServer: { command: "node servers.mjs", url: "http://127.0.0.1:31140/received", reuseExistingServer: false },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
});
