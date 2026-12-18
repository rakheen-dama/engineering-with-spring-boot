export function time(iso: string | null | undefined): string {
  if (!iso) return "–";
  return new Date(iso).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit", hour12: false });
}

export function dateTime(iso: string | null | undefined): string {
  if (!iso) return "–";
  const d = new Date(iso);
  return `${d.toLocaleDateString()} ${time(iso)}`;
}

export function secondsUntil(iso: string | null | undefined, now = Date.now()): number | null {
  if (!iso) return null;
  return (new Date(iso).getTime() - now) / 1000;
}

/** 2:00, 0:07 */
export function minutes(seconds: number): string {
  const s = Math.max(0, Math.ceil(seconds));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
}

export function short(id: string | null | undefined, n = 8): string {
  if (!id) return "–";
  return id.length > n ? `${id.slice(0, n)}…` : id;
}
