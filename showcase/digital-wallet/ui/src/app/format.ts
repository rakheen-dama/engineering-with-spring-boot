// Amounts are whole cents everywhere; the decimal point is only ever text. One currency, so no symbol (as in the texts
// the backend sends).

const grouped = new Intl.NumberFormat("en-US", { useGrouping: true });

/** 123450 -> 1,234.50; below zero with a real minus sign. */
export function money(cents: number): string {
  const all = Math.abs(cents);
  return `${cents < 0 ? "−" : ""}${grouped.format(Math.trunc(all / 100))}.${String(all % 100).padStart(2, "0")}`;
}

/** +30.00, −30.00, 0.00 */
export const signed = (cents: number) => (cents > 0 ? `+${money(cents)}` : money(cents));

export const MOST = 1_000_000;

export type Typed = { cents: number; problem: null } | { cents: null; problem: string };

/** What somebody typed as an amount: exactly these cents, or the reason why not. Nothing is ever rounded. */
export function parseAmount(text: string, least = 1): Typed {
  const no = (problem: string): Typed => ({ cents: null, problem });
  const typed = text.trim();
  if (!typed) return no("Type an amount, for example 12.50.");
  if (typed.startsWith("-") || typed.startsWith("−")) return no("An amount is above zero.");
  if (typed.includes(",")) return no("Write it without a comma, with a point before the cents: 1234.50.");
  const match = /^(\d*)(?:\.(\d+))?$/.exec(typed);
  if (!match || (!match[1] && !match[2])) return no("Use digits and one point, for example 12.50.");
  if ((match[2]?.length ?? 0) > 2) return no("A cent is the smallest amount: at most two digits after the point. We don't round.");
  const units = match[1].replace(/^0+/, "");
  const cents = units.length > 9 ? Infinity : Number(units + (match[2] ?? "").padEnd(2, "0"));
  if (cents > MOST) return no(`At most ${money(MOST)} at a time.`);
  if (cents < least) return no(`At least ${money(least)}.`);
  return { cents, problem: null };
}

/** 1250 -> "12.50", as typed. */
export const plainAmount = (cents: number) => `${Math.trunc(cents / 100)}.${String(cents % 100).padStart(2, "0")}`;

// Times are the server's, in UTC, as the backend's facts write them.

/** 14:03:22 */
export const time = (iso: string | null | undefined) => (iso ? new Date(iso).toISOString().slice(11, 19) : "–");

/** 2026-12-18 14:03:22 */
export const dateTime = (iso: string | null | undefined) => (iso ? new Date(iso).toISOString().slice(0, 19).replace("T", " ") : "–");

/** account_closed -> account closed */
export const words = (key: string) => key.replaceAll("_", " ");

export const plural = (n: number, one: string, many = `${one}s`) => `${grouped.format(n)} ${n === 1 ? one : many}`;

export const HANDLE = /^[a-z0-9-]{3,30}$/;

/** "@Ben-7 " -> "ben-7": handles are lower case, and people write them with an @. */
export const typedHandle = (text: string) => text.trim().replace(/^@/, "").toLowerCase();
