/** 72.4 → "1:12"; what has passed, so never rounded up. */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds + 1e-6));
  const [h, m, rest] = [Math.floor(s / 3600), Math.floor(s / 60) % 60, String(s % 60).padStart(2, "0")];
  return h ? `${h}:${String(m).padStart(2, "0")}:${rest}` : `${m}:${rest}`;
}

/** For a screen reader: "1 minute 12 seconds". */
export function spoken(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds + 1e-6));
  const m = Math.floor(s / 60);
  return [m && plural(m, "minute"), (s % 60 || !m) && plural(s % 60, "second")].filter(Boolean).join(" ");
}

export const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? "" : "s"}`;

/** 41234567 → "41.2 MB" */
export function megabytes(bytes: number): string {
  if (bytes < 1000) return plural(bytes, "byte");
  if (bytes < 1_000_000) return `${Math.round(bytes / 1000)} kB`;
  if (bytes < 1_000_000_000) return `${(bytes / 1_000_000).toFixed(1)} MB`;
  return `${(bytes / 1_000_000_000).toFixed(2)} GB`;
}

/** A limit as it was configured: 524288000 → "500 MB", 5368709120 → "5 GB". */
export function limit(bytes: number): string {
  for (const [unit, name] of [[2 ** 30, "GB"], [2 ** 20, "MB"]] as const) if (bytes % unit === 0) return `${bytes / unit} ${name}`;
  return megabytes(bytes).replace(".0 ", " ");
}

export const megabits = (bitsPerSecond: number) => `${(bitsPerSecond / 1_000_000).toFixed(1)} Mbit/s`;

const time = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
const day = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
export const timeOfDay = (iso: string) => time.format(new Date(iso));
export const dayAndTime = (iso: string) => day.format(new Date(iso));

/** How long something took: "140 ms", "4.9 s", "1 min 12 s". */
export function took(ms: number): string {
  if (ms < 1000) return `${Math.max(0, Math.round(ms))} ms`;
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} s`;
  return `${Math.floor(ms / 60_000)} min ${Math.round((ms % 60_000) / 1000)} s`;
}
