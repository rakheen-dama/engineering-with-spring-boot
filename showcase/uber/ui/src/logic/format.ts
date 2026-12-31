import type { Fact } from "../app/types.ts";

export const money = (cents: number) => `$${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, "0")}`;
/** On the viewer's own clock and zone. */
export const clock = (iso: string, seconds = false) => new Date(iso).toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit", ...(seconds ? { second: "2-digit" } : {}) });
export const day = (iso: string) => new Date(iso).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short" });
export const minutes = (seconds: number) => `${Math.max(1, Math.round(seconds / 60))} min`;
/** Seconds that are left, never one too few while there is any time. */
export const secondsLeft = (ms: number) => Math.max(0, Math.ceil(ms / 1000));
export const several = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;
export const said = ({ text, at }: Fact) => (at ? text.replaceAll("{at}", clock(at, true)) : text);

/** "9:42" while there are minutes, then "42 s". */
export function timeLeft(ms: number): string {
  const s = secondsLeft(ms);
  return s >= 60 ? `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}` : `${s} s`;
}

/** On this shift, against a phone that sends one every 5 s. */
export const pingsInstead = (sent: number, shiftMs: number) => `${several(sent, "ping")} instead of ${Math.floor(shiftMs / 5000) + 1}`;
