import { setTimeout as sleep } from "node:timers/promises";

// Waiting is always for a condition with a deadline. The exceptions are the durations ACCEPTANCE.md itself names.

type Maybe<T> = T | undefined | null | false;
class TooLate extends Error {}

/** Until fn gives something truthy, which is returned. An error counts as "not yet", an answer that comes after the deadline as none. */
export async function by<T>(deadline: number, what: string, fn: () => Promise<Maybe<T>> | Maybe<T>, every = 250): Promise<T> {
  const began = Date.now();
  if (began >= deadline) throw new Error(`the limit was over ${((began - deadline) / 1000).toFixed(1)} s before it could be looked at: ${what}`);
  let last: unknown;
  for (;;) {
    try {
      const value = await fn();
      if (value && Date.now() > deadline) throw new TooLate("it was so, but only after the deadline");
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
export const within = <T>(seconds: number, what: string, fn: () => Promise<Maybe<T>> | Maybe<T>, every?: number) => by(Date.now() + seconds * 1000, what, fn, every);

/** A duration that ACCEPTANCE.md names ("after 8 s", "after 30 s"), or a minute's end. Nothing else waits like this. */
export const named = async (until: number) => {
  while (Date.now() < until) await sleep(Math.min(250, Math.max(1, until - Date.now())));
};
