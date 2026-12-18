import { useEffect, useState } from "react";

// Hash routing (#/product?id=12): the app serves one index.html, no server-side routes needed.

export interface Route {
  screen: string;
  params: URLSearchParams;
}

function parse(): Route {
  const raw = window.location.hash.replace(/^#\/?/, "");
  const [screen, query] = raw.split("?");
  return { screen: screen || "catalogue", params: new URLSearchParams(query ?? "") };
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

export function go(screen: string, params?: Record<string, string>) {
  const query = params ? `?${new URLSearchParams(params)}` : "";
  window.location.hash = `#/${screen}${query}`;
}
