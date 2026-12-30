import { setTimeout as sleep } from "node:timers/promises";

// Waiting is always for a condition with a deadline. The exceptions are the durations ACCEPTANCE.md itself names.

/** Milliseconds left until a moment; never negative, and never 0, which Playwright reads as "no limit". */
export const left = (deadline: number) => Math.max(1, deadline - Date.now());

type Maybe<T> = T | undefined | null | false;

/** Until fn gives something truthy, which is returned. An error counts as "not yet", an answer that comes after the deadline as none. */
export async function by<T>(deadline: number, what: string, fn: () => Promise<Maybe<T>> | Maybe<T>, every = 250): Promise<T> {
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

export const within = <T>(seconds: number, what: string, fn: () => Promise<Maybe<T>> | Maybe<T>, every?: number) => by(Date.now() + seconds * 1000, what, fn, every);

/** A duration that ACCEPTANCE.md names ("10 s later", "and 15 s more"), or an offer's own end. Nothing else waits like this. */
export const named = async (until: number) => {
  while (Date.now() < until) await sleep(Math.min(250, left(until)));
};
