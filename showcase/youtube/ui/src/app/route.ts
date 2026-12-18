import { useSyncExternalStore } from "react";

// Addresses are paths; the gateway answers any of them with this page.

export type Route = { screen: "shelf" | "upload" | "bench" | "nowhere" } | { screen: "watch"; id: string } | { screen: "own"; id: string };

const ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

export function routeOf(path: string): Route {
  const [first, id, more] = path.replace(/^\/+|\/+$/g, "").split("/");
  if (!first) return { screen: "shelf" };
  if (!id && (first === "upload" || first === "bench")) return { screen: first };
  if (id && !more && ID.test(id) && (first === "clips" || first === "bench")) return first === "clips" ? { screen: "watch", id } : { screen: "own", id };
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
