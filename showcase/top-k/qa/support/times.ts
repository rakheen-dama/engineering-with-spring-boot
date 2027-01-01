import { ZONE } from "./env.ts";

// The network's time, worked out here for the truth alone (contracts/windows.md says the rules in words). Everything is ms since 1970, and every
// span is [start, end). `checks/support.spec.ts` holds it against contracts/vectors/windows.json and freshness.json.

export const WINDOWS = ["last-60-minutes", "today", "this-month", "ever"] as const;
export type Window = (typeof WINDOWS)[number];
export interface Span {
  start: number;
  end: number;
}
export type Kind = "hour" | "day" | "month";
export interface SheetSpan extends Span {
  kind: Kind;
  id: string;
}

export const MINUTE = 60_000;
export const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;
export const floor = (at: number, unit: number) => Math.floor(at / unit) * unit;

const formats = new Map<string, Intl.DateTimeFormat>();
function local(at: number, zone: string) {
  let format = formats.get(zone);
  if (!format) formats.set(zone, (format = new Intl.DateTimeFormat("en-GB", { timeZone: zone, hourCycle: "h23", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit" })));
  return Object.fromEntries(format.formatToParts(at).map((p) => [p.type, p.value])) as Record<"year" | "month" | "day" | "hour" | "minute" | "second", string>;
}
/** The date there, as 2026-12-31. */
export function dateOf(at: number, zone = ZONE): string {
  const { year, month, day } = local(at, zone);
  return `${year}-${month}-${day}`;
}
/** So many days on in the calendar. */
export const addDays = (date: string, days: number) => new Date(Date.parse(`${date}T00:00:00Z`) + days * DAY).toISOString().slice(0, 10);
const nextMonth = (month: string, by = 1) => {
  const [y, m] = month.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1 + by, 1)).toISOString().slice(0, 7);
};

const starts = new Map<string, number>();
/** The first moment of a date there: the first whole hour on which the calendar shows it (the zones are whole hours from UTC). */
export function dayStart(date: string, zone = ZONE): number {
  const key = `${zone} ${date}`;
  let start = starts.get(key);
  if (start === undefined) {
    start = Date.parse(`${date}T00:00:00Z`) - 15 * HOUR;
    while (dateOf(start, zone) < date) start += HOUR;
    starts.set(key, start);
  }
  return start;
}
/** When the clock there shows this on that date: momentOf("2026-12-30", "15:20"). */
export function momentOf(date: string, time: string, zone = ZONE): number {
  const minutes = Number(time.slice(0, 2)) * 60 + Number(time.slice(3));
  for (let at = dayStart(date, zone) + (minutes % 60) * MINUTE; dateOf(at, zone) === date; at += HOUR) if (hourAndMinute(at, zone) === time) return at;
  throw new Error(`${date} has no ${time}`);
}
const day = (date: string, zone: string): SheetSpan => ({ kind: "day", id: date, start: dayStart(date, zone), end: dayStart(addDays(date, 1), zone) });
const month = (id: string, zone: string): SheetSpan => ({ kind: "month", id, start: dayStart(`${id}-01`, zone), end: dayStart(`${nextMonth(id)}-01`, zone) });
const hour = (start: number): SheetSpan => ({ kind: "hour", id: `${new Date(start).toISOString().slice(0, 13)}Z`, start, end: start + HOUR });

/** What a window covers at a moment; *ever* is everything. */
export function windowAt(window: Window, now: number, zone = ZONE): Span {
  if (window === "last-60-minutes") return { start: floor(now, MINUTE) - 59 * MINUTE, end: floor(now, MINUTE) + MINUTE };
  if (window === "today") return day(dateOf(now, zone), zone);
  if (window === "this-month") return month(dateOf(now, zone).slice(0, 7), zone);
  return { start: -Infinity, end: Infinity };
}

export const hourSheet = (at: number) => hour(floor(at, HOUR));
export const daySheet = (at: number, zone = ZONE) => day(dateOf(at, zone), zone);
/** The sheets that are listed at a moment: 24 full hours, 8 full days, 2 full months, the latest first. */
export function sheetsAt(now: number, zone = ZONE): SheetSpan[] {
  const [today, thisMonth] = [dateOf(now, zone), dateOf(now, zone).slice(0, 7)];
  return [
    ...Array.from({ length: 24 }, (_, i) => hour(floor(now, HOUR) - (i + 1) * HOUR)),
    ...Array.from({ length: 8 }, (_, i) => day(addDays(today, -1 - i), zone)),
    ...Array.from({ length: 2 }, (_, i) => month(nextMonth(thisMonth, -1 - i), zone)),
  ];
}
/** The last day on which a loan of this sheet can still come in: the date of the last moment before its end + 7 × 24 h. */
export const openUntilDay = (sheet: Span, zone = ZONE) => dateOf(sheet.end + 7 * DAY - 1, zone);

const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
/** 25 December */
export const dayInWords = (date: string) => `${Number(date.slice(8))} ${MONTHS[Number(date.slice(5, 7)) - 1]}`;
/** 14:03:07, and the date if it isn't that of the answer. */
export function clock(at: number, serverTime: number, zone = ZONE): string {
  const { hour, minute, second } = local(at, zone);
  const date = dateOf(at, zone);
  return `${hour}:${minute}:${second}${date === dateOf(serverTime, zone) ? "" : ` on ${dayInWords(date)}`}`;
}
/** 13:08, as in "since 13:08". */
export const hourAndMinute = (at: number, zone = ZONE) => `${local(at, zone).hour}:${local(at, zone).minute}`;

export type State = "live" | "catching-up" | "stopped";
/** What an answer with these times has to say. */
export const stateOf = (serverTime: number, computedAt: number, countedUpTo: number): State =>
  serverTime - computedAt > 10_000 ? "stopped" : serverTime - countedUpTo <= 10_000 ? "live" : "catching-up";
export const stoppedLine = (countedUpTo: number, serverTime: number, zone = ZONE) => `Counting has stopped. Figures as of ${clock(countedUpTo, serverTime, zone)}`;
export const offlineLine = (countedUpTo: number, serverTime: number, zone = ZONE) => `Can't reach the board. Figures from ${clock(countedUpTo, serverTime, zone)}`;
