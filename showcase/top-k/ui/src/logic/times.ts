// Every time is written in the network's zone, whatever the browser's is (contracts/windows.md).
const known = new Map<string, Intl.DateTimeFormat>();
function format(zone: string, name: string, options: Intl.DateTimeFormatOptions) {
  const key = `${zone} ${name}`;
  let found = known.get(key);
  if (!found) {
    const make = (timeZone: string, more = {}) => new Intl.DateTimeFormat("en-GB", { ...options, ...more, timeZone });
    try {
      found = make(zone);
    } catch {
      found = make("UTC", options.hour ? { timeZoneName: "short" } : {}); // a zone this browser doesn't know: say which one it is
    }
    known.set(key, found);
  }
  return found;
}
const at = (iso: string) => new Date(iso);

export const second = (zone: string, iso: string) => format(zone, "second", { hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23" }).format(at(iso));
export const minute = (zone: string, iso: string) => format(zone, "minute", { hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(at(iso));
export const day = (zone: string, iso: string) => format(zone, "day", { day: "numeric", month: "long" }).format(at(iso));
const weekday = (zone: string, iso: string) => format(zone, "weekday", { weekday: "long" }).format(at(iso));
const month = (zone: string, iso: string) => format(zone, "month", { month: "long", year: "numeric" }).format(at(iso));
const zoneName = (zone: string, iso: string) => format(zone, "zone", { timeZoneName: "short" }).formatToParts(at(iso)).find((p) => p.type === "timeZoneName")!.value;

/** "14:03:07", and with its date if that isn't `now`'s. */
export const moment = (zone: string, iso: string, now: string) => `${second(zone, iso)}${day(zone, iso) === day(zone, now) ? "" : ` on ${day(zone, iso)}`}`;

/** A date without a time ("2026-12-25") is the same day everywhere. */
export const plainDay = (date: string) => day("UTC", `${date}T00:00:00.000Z`);
export const plainWeekday = (date: string) => `${weekday("UTC", `${date}T00:00:00.000Z`).slice(0, 3)} ${plainDay(date)}`;

const HOUR = 3_600_000;
const shifted = (iso: string, ms: number) => new Date(Date.parse(iso) + ms).toISOString();

/** The same, short, for a list. */
export function shortSheetName(kind: "hour" | "day" | "month", zone: string, start: string, end: string) {
  const name = sheetName(kind, zone, start, end);
  if (kind === "month") return name;
  return kind === "day" ? name.replace(/^(\w{3})\w*/, "$1") : name.replace(/ on (\d+ \w{3})\w*$/, ", $1");
}

/** A closed window's name. In the night the clocks go back an hour comes twice: then with the zone's name. */
export function sheetName(kind: "hour" | "day" | "month", zone: string, start: string, end: string) {
  if (kind === "month") return month(zone, start);
  if (kind === "day") return `${weekday(zone, start)} ${day(zone, start)}`;
  const twice = [-HOUR, HOUR].some((ms) => minute(zone, shifted(start, ms)) === minute(zone, start));
  return `${minute(zone, start)} to ${minute(zone, end)}${twice ? ` (from ${zoneName(zone, start)})` : ""} on ${day(zone, start)}`;
}
