export function mib(bytes: number | null | undefined): string {
  if (bytes == null) return "–";
  const m = bytes / (1024 * 1024);
  return m >= 1024 ? `${(m / 1024).toFixed(2)} GiB` : `${Math.round(m)} MiB`;
}

export function duration(ms: number | null | undefined): string {
  if (ms == null) return "–";
  const s = Math.round(ms / 1000);
  if (s < 60) return `${s} s`;
  const m = Math.floor(s / 60);
  return `${m}:${String(s % 60).padStart(2, "0")} min`;
}

export function since(iso: string | null, now: number): string {
  if (!iso) return "–";
  return duration(now - Date.parse(iso));
}

export function time(iso: string | null): string {
  return iso ? new Date(iso).toLocaleTimeString() : "–";
}

export const healthWord = { UP: "Healthy", DOWN: "Not ready", UNREACHABLE: "Not answering" } as const;
export const healthTone = { UP: "ok", DOWN: "warn", UNREACHABLE: "error" } as const;

export const actionTone = { running: "info", succeeded: "ok", failed: "error", "timed-out": "error", cancelled: "warn" } as const;
export const actionWord = { running: "Running", succeeded: "Succeeded", failed: "Failed", "timed-out": "Timed out", cancelled: "Cancelled" } as const;
