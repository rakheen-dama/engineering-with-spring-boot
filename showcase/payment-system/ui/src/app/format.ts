// Amounts are whole minor units (cents) in the API and stay whole here: the decimal point is only ever text.

const format = (currency: string, signed: boolean) =>
  new Intl.NumberFormat("en-US", { style: "currency", currency: currency.toUpperCase(), signDisplay: signed ? "exceptZero" : "auto" });

const digits = (currency: string) => format(currency, false).resolvedOptions().maximumFractionDigits ?? 2;

/** 2499 usd -> $24.99 */
export function money(amount: number, currency: string): string {
  return format(currency, false).format(amount / 10 ** digits(currency)).replace("-", "−");
}

/** For the ledger: 2499 -> +$24.99, -2499 -> −$24.99, 0 -> $0.00 */
export function signed(amount: number, currency: string): string {
  return format(currency, true).format(amount / 10 ** digits(currency)).replace("-", "−");
}

/** "12.50" -> 1250; null when it isn't an amount the API takes (1 to 99,999,999 minor units). */
export function parseAmount(text: string, currency: string): number | null {
  const places = digits(currency);
  const match = /^(\d{1,9})(?:\.(\d+))?$/.exec(text.trim());
  if (!match || (match[2]?.length ?? 0) > places) return null;
  const amount = Number(match[1] + (match[2] ?? "").padEnd(places, "0"));
  return amount >= 1 && amount <= 99_999_999 ? amount : null;
}

/** 1250 usd -> "12.50", as typed. */
export function plainAmount(amount: number, currency: string): string {
  return (amount / 10 ** digits(currency)).toFixed(digits(currency));
}

// Times are UTC on every screen: a settlement day is a UTC day, and the backend's facts are in UTC.

/** 14:03:22 */
export const time = (iso: string | null | undefined) => (iso ? new Date(iso).toISOString().slice(11, 19) : "–");

/** 2026-12-18 14:03:22 */
export const dateTime = (iso: string | null | undefined) => (iso ? new Date(iso).toISOString().slice(0, 19).replace("T", " ") : "–");

export const today = () => new Date().toISOString().slice(0, 10);

/** 1258291 -> 1.2 MB */
export function bytes(n: number): string {
  if (n < 1000) return `${n} bytes`;
  const units = ["kB", "MB", "GB", "TB"];
  let value = n / 1000;
  let unit = 0;
  while (value >= 1000 && unit < units.length - 1) {
    value /= 1000;
    unit++;
  }
  return `${value.toFixed(1)} ${units[unit]}`;
}

/** missing_at_network -> missing at network */
export const words = (key: string) => key.replaceAll("_", " ");

export const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;
