import { day, minute } from "./times.ts";
import type { Window } from "./types.ts";

export const TABS: Record<Window, string> = { "last-60-minutes": "Last 60 minutes", today: "Today", "this-month": "This month", ever: "Ever" };
export const HEADINGS: Record<Window, string> = { "last-60-minutes": "Most lent in the last 60 minutes", today: "Most lent today", "this-month": "Most lent this month", ever: "Most lent ever" };

/** A window's exact span. The date is always there where a day begins: counting may have stopped yesterday. */
export function since(window: Window, zone: string, start: string | null, now: string): string {
  if (start === null) return "since the first loan";
  if (window === "this-month") return `since ${day(zone, start)}`;
  const other = window === "today" || day(zone, start) !== day(zone, now);
  return `since ${minute(zone, start)}${other ? ` on ${day(zone, start)}` : ""}`;
}
