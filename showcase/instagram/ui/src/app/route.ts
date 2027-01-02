import { useSyncExternalStore } from "react";

const listeners = new Set<() => void>();
const places = new Map<string, number>();
let here = window.location.pathname;
window.history.scrollRestoration = "manual";

let back = false;
/** This screen was reached with the browser's Back (or Forward), so it should be as it was. */
export const cameBack = () => back;

function moved(byBack: boolean) {
  back = byBack;
  places.set(here, window.scrollY);
  here = window.location.pathname;
  window.scrollTo(0, 0);
  listeners.forEach((l) => l());
}
window.addEventListener("popstate", () => moved(true));

export function go(path: string, replace = false) {
  if (path === window.location.pathname) return void window.scrollTo(0, 0);
  window.history[replace ? "replaceState" : "pushState"](null, "", path);
  moved(false);
}

/** How far down this screen was when it was left. */
export const placeOn = (path: string) => places.get(path) ?? 0;

const subscribe = (l: () => void) => {
  listeners.add(l);
  return () => void listeners.delete(l);
};
export const usePath = () => useSyncExternalStore(subscribe, () => window.location.pathname);
