/** As the services count: 1 MB is 1,048,576 bytes. 40000000 → "38.1 MB", 8388608 → "8 MB". */
export function bytes(n: number): string {
  if (n < 1024) return several(n, "byte");
  for (const [unit, name] of [[2 ** 30, "GB"], [2 ** 20, "MB"]] as const) if (n >= unit) return `${round(n / unit)} ${name}`;
  return `${round(n / 1024)} kB`;
}
const round = (n: number) => (Math.round(n * 10) / 10).toString();

export const whole = (n: number) => n.toLocaleString("en-GB");
export const several = (n: number, one: string, many = `${one}s`) => `${whole(n)} ${n === 1 ? one : many}`;

/** 72.4 → "1:12" */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds + 1e-6));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
}

const day = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "long" });
const dayOfYear = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "long", year: "numeric" });
const exact = new Intl.DateTimeFormat("en-GB", { dateStyle: "long", timeStyle: "short" });

/** How long ago, for a person. */
export function ago(iso: string, now = Date.now()): string {
  const then = new Date(iso);
  const minutes = Math.floor((now - then.getTime()) / 60_000);
  if (minutes < 1) return "just now";
  if (minutes < 60) return `${several(minutes, "minute")} ago`;
  if (minutes < 24 * 60) return `${several(Math.floor(minutes / 60), "hour")} ago`;
  if (minutes < 7 * 24 * 60) return `${several(Math.floor(minutes / (24 * 60)), "day")} ago`;
  return (then.getFullYear() === new Date(now).getFullYear() ? day : dayOfYear).format(then);
}
export const exactly = (iso: string) => exact.format(new Date(iso));
/** A post's id is a UUIDv7: it begins with when it was made. */
export const madeAt = (postId: string) => parseInt(postId.replaceAll("-", "").slice(0, 12), 16);
