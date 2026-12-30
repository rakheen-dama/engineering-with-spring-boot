import { useSyncExternalStore } from "react";
import { placeFrom, type Place } from "../logic/geo";

const listeners = new Set<() => void>();
const told = () => listeners.forEach((l) => l());
window.addEventListener("popstate", told);

export function go(path: string) {
  if (path !== window.location.pathname) window.history.pushState(null, "", path);
  window.scrollTo(0, 0);
  told();
}

const subscribe = (l: () => void) => {
  listeners.add(l);
  return () => void listeners.delete(l);
};
export const usePath = () => useSyncExternalStore(subscribe, () => window.location.pathname);

const CITY: Place = { lat: -26.2041, lng: 28.0473 };
const asked = () => placeFrom(new URLSearchParams(window.location.search).get("at"));
/** `?at=<lat>,<lng>` of the address this page was opened with: another screen looks at the same part of the city. */
const opened = asked();
/** Where a map begins; `null` if nobody said. */
export const askedFor = () => asked() ?? opened;
export const startingAt = (): Place => askedFor() ?? CITY;
