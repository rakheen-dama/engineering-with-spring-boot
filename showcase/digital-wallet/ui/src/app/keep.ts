// What this tab keeps across a reload, when the browser lets it. Storage may be blocked by a policy or be full, and then
// every use of it throws. Nothing on the page depends on it: what matters now lives in memory, and whoever needs to know
// that something wasn't kept gets false.

type Which = "sessionStorage" | "localStorage";

export function read(which: Which, name: string): string | null {
  try {
    return globalThis[which].getItem(name);
  } catch {
    return null;
  }
}

/** Null removes it. False: the browser refused, and after a reload this page won't know. */
export function keep(which: Which, name: string, value: string | null): boolean {
  try {
    if (value === null) globalThis[which].removeItem(name);
    else globalThis[which].setItem(name, value);
    return true;
  } catch {
    return false;
  }
}

/** Whether anything chosen on this page outlives a reload. */
export const remembers = () => keep("sessionStorage", "pennywell-probe", "1") && keep("sessionStorage", "pennywell-probe", null);
