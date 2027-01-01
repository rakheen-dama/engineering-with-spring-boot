import { useSyncExternalStore } from "react";

const listeners = new Set<() => void>();
const told = () => listeners.forEach((l) => l());
window.addEventListener("popstate", told);

const here = () => window.location.pathname + window.location.search;

/** `replace`: the page went there by itself, so "back" doesn't lead through it. */
export function go(address: string, replace = false) {
  const path = window.location.pathname;
  if (address !== here()) window.history[replace ? "replaceState" : "pushState"](null, "", address);
  if (window.location.pathname !== path) window.scrollTo(0, 0);
  told();
}

const subscribe = (l: () => void) => {
  listeners.add(l);
  return () => void listeners.delete(l);
};
export const useAddress = () => useSyncExternalStore(subscribe, here);
