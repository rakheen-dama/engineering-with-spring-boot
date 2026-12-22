import type { ActivityType } from "../recorder/types.ts";

/** 1:02:03, or 2:03. */
export function clock(seconds: number): string {
  const [h, m, s] = [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, Math.floor(seconds) % 60];
  return h ? `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}` : `${m}:${String(s).padStart(2, "0")}`;
}

/** The same for somebody who listens. */
export function spokenTime(seconds: number): string {
  const part = (n: number, name: string) => (n ? `${n} ${name}${n === 1 ? "" : "s"}` : "");
  return [part(Math.floor(seconds / 3600), "hour"), part(Math.floor(seconds / 60) % 60, "minute"), part(Math.floor(seconds) % 60, "second")].filter(Boolean).join(" ") || "0 seconds";
}

/** Cut, not rounded: 10 km are 10 km once they are run. */
export const kilometres = (metres: number) => (metres >= 100_000 ? (Math.floor(metres / 100) / 10).toFixed(1) : (Math.floor(metres / 10) / 100).toFixed(2));

/** Runners count minutes a kilometre, riders kilometres an hour. Null: too little to say. */
export function speed(type: ActivityType, metres: number, seconds: number): { value: string; unit: string } | null {
  if (metres < 50 || seconds < 10) return null;
  if (type === "RIDE") return { value: ((metres / seconds) * 3.6).toFixed(1), unit: "km/h" };
  const pace = seconds / (metres / 1000);
  return pace < 3600 ? { value: clock(Math.round(pace)), unit: "min/km" } : null;
}

export const timeOfDay = (at: string | number) => new Intl.DateTimeFormat(undefined, { hour: "2-digit", minute: "2-digit" }).format(new Date(at));

/** "Today 14:02", "Yesterday 14:02", "Tue 2 Dec, 14:02". */
export function when(at: string, now = Date.now()): string {
  const date = new Date(at);
  const day = (ms: number) => new Date(ms).setHours(0, 0, 0, 0);
  const days = Math.round((day(now) - day(date.getTime())) / 86_400_000);
  if (days === 0) return `Today ${timeOfDay(at)}`;
  if (days === 1) return `Yesterday ${timeOfDay(at)}`;
  const year = date.getFullYear() === new Date(now).getFullYear() ? undefined : "numeric";
  return `${new Intl.DateTimeFormat(undefined, { weekday: "short", day: "numeric", month: "short", year }).format(date)}, ${timeOfDay(at)}`;
}

export function country(code: string): string {
  try {
    return new Intl.DisplayNames(undefined, { type: "region" }).of(code) ?? code;
  } catch {
    return code;
  }
}

export const noun = (type: ActivityType) => (type === "RIDE" ? "ride" : "run");
