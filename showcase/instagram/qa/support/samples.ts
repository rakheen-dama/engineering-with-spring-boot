import { readFileSync, statSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { within } from "./wait.ts";

// run.sh's samples (../samples.py) are made in the background after `up`, and hold the one slot for photos meanwhile: the journeys wait for them.

const LOG = process.env.QA_SAMPLES_LOG ?? fileURLToPath(new URL("../../build/samples.log", import.meta.url));
/** samples.py gives up by itself after 15 minutes. */
const LIMIT = 16 * 60;

/**
 * Until the log says how the samples ended; its last line, or null if there is nothing to wait for: no log, or one from before this start of the app
 * (run.sh begins it anew at the end of each `up`).
 */
export async function samplesAreOver(appStarted: number, log = LOG, seconds = LIMIT): Promise<string | null> {
  const written = () => statSync(log, { throwIfNoEntry: false })?.mtimeMs;
  const last = () => readFileSync(log, "utf8").trim().split("\n").at(-1)!;
  if ((written() ?? 0) < appStarted) return null;
  const over = () => /^samples: (done|given up|nothing to do)\b/.test(last()) && last();
  if (!over()) console.log(`  waiting until the samples are made (${log})`);
  return within(seconds, `setup: the samples are over: ${log} ends with done, given up or nothing to do`, over, 500);
}
