import { defineConfig } from "@playwright/test";
import { CHROME } from "../support/chrome";

// The support code by itself: no app, no containers.
export default defineConfig({ testDir: ".", workers: 1, retries: 0, timeout: 60_000, reporter: "list", outputDir: "../test-results/checks", use: { channel: CHROME.channel, launchOptions: { args: CHROME.args } } });
