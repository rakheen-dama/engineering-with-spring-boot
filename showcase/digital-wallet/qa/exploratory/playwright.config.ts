import base from "../playwright.config";

// The page, tried as an impatient person would: npx playwright test -c exploratory (from qa/, with the app up).
export default { ...base, testDir: ".", testMatch: "*.spec.ts", timeout: 90_000, outputDir: "../test-results/exploratory", reporter: "list", use: { ...base.use, video: "off" as const, screenshot: "only-on-failure" as const } };
