import { setTimeout as sleep } from "node:timers/promises";

// Waiting is always for a condition with a deadline. The exceptions are the durations ACCEPTANCE.md itself names.

/** Milliseconds left until a moment; never negative, and never 0, which Playwright reads as "no limit". */
export const left = (deadline: number) => Math.max(1, deadline - Date.now());

/** Until fn gives something truthy, which is returned. An error counts as "not yet", an answer that comes after the deadline as none. */
export async function by<T>(deadline: number, what: string, fn: () => Promise<T | undefined | null | false> | T | undefined | null | false, every = 250): Promise<T> {
  const began = Date.now();
  let last: unknown;
  for (;;) {
    try {
      const value = await fn();
      if (value && Date.now() > deadline) throw new TooLate();
      if (value) return value as T;
      last = undefined;
    } catch (e) {
      last = e;
    }
    if (Date.now() + every > deadline) break;
    await sleep(every);
  }
  throw new Error(`not within ${((deadline - began) / 1000).toFixed(1)} s: ${what}${last ? ` (last error: ${last instanceof Error ? last.message : last})` : ""}`);
}

class TooLate extends Error {
  constructor() {
    super("it was so, but only after the deadline");
  }
}

export const within = <T>(seconds: number, what: string, fn: () => Promise<T | undefined | null | false> | T | undefined | null | false, every?: number) =>
  by(Date.now() + seconds * 1000, what, fn, every);

/** A duration that ACCEPTANCE.md names ("at second 30", "120 s after the kill"). Nothing else waits like this. */
export const named = async (until: number) => {
  while (Date.now() < until) await sleep(Math.min(250, left(until)));
};

/** "1:05" for 65.4. */
export const clock = (seconds: number) => `${Math.floor(seconds / 60)}:${String(Math.floor(seconds % 60)).padStart(2, "0")}`;
