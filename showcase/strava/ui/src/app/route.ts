import { useSyncExternalStore } from "react";

const listeners = new Set<() => void>();
const told = () => listeners.forEach((l) => l());
window.addEventListener("popstate", told);

const currentPath = () => window.location.pathname;

export function go(path: string, replace = false) {
  if (path !== currentPath()) window.history[replace ? "replaceState" : "pushState"](null, "", path);
  window.scrollTo(0, 0);
  told();
}

export function usePath(): string {
  return useSyncExternalStore((l) => {
    listeners.add(l);
    return () => void listeners.delete(l);
  }, currentPath);
}
