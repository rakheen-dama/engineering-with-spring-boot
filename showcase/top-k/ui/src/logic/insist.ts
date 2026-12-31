import { Failure } from "./http.ts";

const PAUSES_MS = [500, 1000];
const later = (e: unknown) => e instanceof Failure && (e.status === 0 || e.status >= 502);

/** Asks again for an answer that got lost. Only for what may be done twice. */
export async function insist<T>(send: () => Promise<T>, pause = (ms: number) => new Promise<void>((then) => setTimeout(then, ms))): Promise<T> {
  for (const ms of PAUSES_MS) {
    try {
      return await send();
    } catch (e) {
      if (!later(e)) throw e;
      await pause(ms);
    }
  }
  return send();
}
