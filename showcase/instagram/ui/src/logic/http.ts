/** Status 0: no answer, or only half of one, which is none. */
export interface Answer { status: number; json: unknown }
export interface Asked { method: string; path: string; as: string | null; body?: unknown; key?: string; signal: AbortSignal }
/** For "Behind the scenes": never a header or a body. */
export interface Call { method: string; path: string; status: number | null; durationMs: number; traceId: string | null; background: boolean }

/** contracts/README.md, "Timeouts": longer than the gateway's own limits, so its answer comes first. */
export const DEADLINE_MS = 14_000;

/** Never throws. */
export async function ask({ method, path, as, body, key, signal }: Asked, log: (call: Omit<Call, "background">) => void): Promise<Answer> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (as) headers["X-Acting-As"] = as;
  if (key) headers["Idempotency-Key"] = key;
  const started = performance.now();
  let status = 0;
  let traceId: string | null = null;
  let json: unknown = null;
  try {
    const response = await fetch(path, {
      method, headers, credentials: "omit", cache: "no-store", body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.any([signal, AbortSignal.timeout(DEADLINE_MS)]),
    });
    traceId = response.headers.get("X-Trace-Id");
    const text = await response.text();
    try {
      json = text ? JSON.parse(text) : null;
      status = response.status;
    } catch {
      status = response.status < 400 ? 0 : response.status; // a page where an answer should be
    }
  } catch {
    // No network, the deadline, or somebody else is here now.
  }
  if (!signal.aborted) log({ method, path, status: status || null, durationMs: Math.round(performance.now() - started), traceId });
  return { status, json };
}
