import { useSyncExternalStore } from "react";

// Addresses are paths (/movements/mv_...): the gateway answers any of them with this page.

export type Route =
  | { screen: "wallet" | "money" | "books" | "outside" | "nowhere" }
  | { screen: "story"; kind: "movements" | "top-ups" | "cash-outs"; id: string };

export function routeOf(path: string): Route {
  const [first, id, more] = path.replace(/^\/+|\/+$/g, "").split("/");
  if (!first) return { screen: "wallet" };
  if (!id && (first === "money" || first === "books" || first === "outside")) return { screen: first };
  if (id && !more && (first === "movements" || first === "top-ups" || first === "cash-outs")) return { screen: "story", kind: first, id };
  return { screen: "nowhere" };
}

const listeners = new Set<() => void>();
const told = () => listeners.forEach((l) => l());
window.addEventListener("popstate", told);

export const currentPath = () => window.location.pathname;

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

/** Where a top-up or cash-out has its page. */
export const storyPath = (reference: string) => (reference.startsWith("co_") ? `/cash-outs/${reference}` : `/top-ups/${reference}`);
