import { useEffect, useState } from "react";

// Hash routing (#/payments?id=pi_...): the app serves one index.html, no server-side routes needed.

export interface Route {
  screen: string;
  params: URLSearchParams;
}

function parse(): Route {
  const [screen, query] = window.location.hash.replace(/^#\/?/, "").split("?");
  return { screen, params: new URLSearchParams(query ?? "") };
}

export function useRoute(): Route {
  const [route, setRoute] = useState(parse);
  useEffect(() => {
    const on = () => setRoute(parse());
    window.addEventListener("hashchange", on);
    return () => window.removeEventListener("hashchange", on);
  }, []);
  return route;
}

export function link(screen: string, params: Record<string, string | null | undefined> = {}): string {
  const kept = Object.entries(params).filter((e): e is [string, string] => !!e[1]);
  return `#/${screen}${kept.length ? `?${new URLSearchParams(kept)}` : ""}`;
}

export function go(screen: string, params?: Record<string, string | null | undefined>) {
  window.location.hash = link(screen, params);
}
