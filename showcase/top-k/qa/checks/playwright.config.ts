import { defineConfig } from "@playwright/test";

// The support code by itself: no app, no containers. One check answers at this address itself.
process.env.BASE_URL = "http://127.0.0.1:31389";
process.env.DESK_PASS_KEY = "test-key-0123456789abcdef0123456789abcdef";
export default defineConfig({ testDir: ".", workers: 2, fullyParallel: true, retries: 0, timeout: 30_000, reporter: "list", outputDir: "../test-results/checks" });
