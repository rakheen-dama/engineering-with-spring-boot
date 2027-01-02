// What this browser's tabs are sending, for one another: a lock for each upload, which the browser lets go of when its tab is
// closed, crashes or is loaded again.

const PREFIX = "halfstop-sending-";
/** Not there on an address without TLS, other than localhost. */
const locks = (navigator as { locks?: LockManager }).locks;

/** Holds it until the function that comes back is called. Resolves once it is held, or never will be. */
export function hold(draft: string): Promise<() => void> {
  return new Promise((held) => {
    if (!locks) return held(() => {});
    locks.request(PREFIX + draft, { mode: "shared" }, () => new Promise<void>((letGo) => held(() => letGo()))).catch(() => held(() => {}));
  });
}

/** Once no tab is sending it any more: it is over, or has stopped. */
export const whenLetGo = (draft: string, tell: () => void) => void locks?.request(PREFIX + draft, tell).catch(() => {});

/** The uploads under way in any tab; null: nobody can tell. */
export async function sendingNow(): Promise<ReadonlySet<string> | null> {
  try {
    const { held = [] } = await locks!.query();
    return new Set(held.flatMap(({ name }) => (name?.startsWith(PREFIX) ? [name.slice(PREFIX.length)] : [])));
  } catch {
    return null;
  }
}
