import { WINDOWS, type Kind, type Window } from "./types.ts";

export type Screen = { name: "board"; window: Window; title: string | null; wall: boolean } | { name: "sheets"; open: { kind: Kind; id: string } | null } | { name: "counting" } | { name: "desks" } | { name: "nowhere" };

export const TITLE_ID = /^[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}$/;

export function screenAt(address: string): Screen {
  const url = new URL(address, "http://page");
  const path = url.pathname.replace(/(.)\/$/, "$1");
  if (path === "/") {
    const window = url.searchParams.get("window");
    return { name: "board", window: WINDOWS.find((w) => w === window) ?? "last-60-minutes", title: url.searchParams.get("title") || null, wall: url.searchParams.get("wall") === "1" };
  }
  if (path === "/counting") return { name: "counting" };
  if (path === "/desks") return { name: "desks" };
  if (path === "/sheets") return { name: "sheets", open: null };
  const sheet = /^\/sheets\/(hour|day|month)\/([0-9TZ-]{4,20})$/.exec(path);
  return sheet ? { name: "sheets", open: { kind: sheet[1] as Kind, id: sheet[2] } } : { name: "nowhere" };
}

export function boardAt({ window, title = null, wall = false }: { window: Window; title?: string | null; wall?: boolean }) {
  const search = new URLSearchParams();
  if (window !== "last-60-minutes") search.set("window", window);
  if (title) search.set("title", title);
  if (wall) search.set("wall", "1");
  return `/${search.size ? `?${search}` : ""}`;
}
