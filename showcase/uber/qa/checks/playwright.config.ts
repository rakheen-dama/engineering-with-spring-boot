import { defineConfig } from "@playwright/test";

// The support code by itself: no app, no containers.
export default defineConfig({ testDir: ".", workers: 2, fullyParallel: true, retries: 0, timeout: 30_000, reporter: "list", outputDir: "../test-results/checks" });
