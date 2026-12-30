/** Status 0: no answer, or only half of one, which is none. */
export interface Answer { status: number; json: unknown }
export interface Asked { method: string; path: string; as: string | null; body?: unknown; deadlineMs: number; signal?: AbortSignal }
/** For "Behind the scenes": never a header or a body. */
export interface Call { method: string; path: string; status: number | null; durationMs: number; traceId: string | null; background: boolean }

export const DEADLINE_MS = 8_000;

/** Never throws. The page and the driver's phone in its worker both ask through this. */
export async function ask({ method, path, as, body, deadlineMs, signal }: Asked, log: (call: Omit<Call, "background">) => void): Promise<Answer> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (as) headers["X-Acting-As"] = as;
  const deadline = AbortSignal.timeout(deadlineMs);
  const started = performance.now();
  let status = 0;
  let traceId: string | null = null;
  let json: unknown = null;
  try {
    const response = await fetch(path, { method, headers, credentials: "omit", cache: "no-store", body: body === undefined ? undefined : JSON.stringify(body), signal: signal ? AbortSignal.any([signal, deadline]) : deadline });
    traceId = response.headers.get("X-Trace-Id");
    const text = await response.text();
    try {
      json = text ? JSON.parse(text) : null;
      status = response.status;
    } catch {
      status = response.status < 400 ? 0 : response.status; // a page where an answer should be
    }
  } catch {
    // No network, the deadline, or somebody else took over.
  }
  if (!signal?.aborted) log({ method, path, status: status || null, durationMs: Math.round(performance.now() - started), traceId });
  return { status, json };
}

// contracts/phone.md, "Asking again"
const PAUSES_MS = [500, 1000, 2000];
const mayWorkLater = (status: number) => status === 0 || [408, 429, 502, 503, 504].includes(status);

/** The same request until it is answered: four tries, unless it is no longer worth it. */
export async function persist(send: () => Promise<Answer>, pause: (ms: number) => Promise<void>, worthIt: () => boolean = () => true): Promise<Answer> {
  for (const ms of PAUSES_MS) {
    const answer = await send();
    if (!mayWorkLater(answer.status) || !worthIt()) return answer;
    await pause(ms);
    if (!worthIt()) return answer;
  }
  return send();
}
