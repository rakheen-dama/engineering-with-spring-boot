import { moment } from "./times.ts";
import type { State } from "./types.ts";

export type Shown = State | "offline";
export const WORDS: Record<Shown, string> = { live: "live", "catching-up": "catching up", stopped: "stopped", offline: "offline" };
const plain = new Intl.NumberFormat("en-GB");
export const number = (n: number) => plain.format(n);
export const count = (n: number, one: string, many = `${one}s`) => `${number(n)} ${n === 1 ? one : many}`;

const about = (n: number) => (n >= 1000 ? Math.round(n / 100) * 100 : n >= 100 ? Math.round(n / 10) * 10 : n);

/** The line, word for word as in contracts/freshness.md. No figures: the page never had an answer. */
export function freshnessLine(shown: Shown, figures: { zone: string; countedUpTo: string; serverTime: string; waiting?: number } | null): string {
  if (!figures) return "Can't reach the board.";
  const { zone, countedUpTo, serverTime, waiting = 0 } = figures;
  const time = moment(zone, countedUpTo, serverTime);
  if (shown === "offline") return `Can't reach the board. Figures from ${time}`;
  if (shown === "stopped") return `Counting has stopped. Figures as of ${time}`;
  if (shown === "catching-up") return `Counted up to ${time}${waiting > 0 ? `; about ${count(about(waiting), "loan")} waiting` : ""}`;
  const seconds = Math.max(1, Math.ceil((Date.parse(serverTime) - Date.parse(countedUpTo)) / 1000));
  return `Every loan handed in up to ${count(seconds, "second")} ago is counted`;
}
