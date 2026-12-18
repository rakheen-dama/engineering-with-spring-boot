import base from "../playwright.config";

// The UI checks beyond the journeys: npx playwright test -c exploratory/playwright.config.ts
// Paths in a config count from its own folder; the reports belong with the others.
const reports = `../reports/${process.env.QA_RUN ?? `${new Date().toISOString().slice(0, 10)}-exploratory`}`;

export default {
  ...base,
  testDir: ".",
  outputDir: `${reports}/artifacts`,
  reporter: [["list"], ["html", { outputFolder: `${reports}/html`, open: "never" }], ["json", { outputFile: `${reports}/results.json` }]],
};
