import { Failure } from "./http.ts";

const PAUSES_MS = [500, 1000];
const later = (e: unknown) => e instanceof Failure && (e.status === 0 || e.status >= 502);

/** Asks again for an answer that got lost, as long as somebody wants it. Only for what may be done twice. */
export async function insist<T>(send: () => Promise<T>, pause = (ms: number) => new Promise<void>((then) => setTimeout(then, ms)), wanted = () => true): Promise<T> {
  for (const ms of PAUSES_MS) {
    try {
      return await send();
    } catch (e) {
      if (!later(e) || !wanted()) throw e;
      await pause(ms);
      if (!wanted()) throw e;
    }
  }
  return send();
}
