// The one place the UI talks to the backend. Every call is logged (method, path, status, duration and the trace
// id from the X-Trace-Id header) for the "Behind the scenes" panel. Errors are RFC 9457 ProblemDetails.

export interface LoggedCall {
  id: number;
  method: string;
  path: string;
  status: number | null;
  durationMs: number;
  traceId: string | null;
  at: number;
  background: boolean;
}

/** What the backend says it did, on purpose, for the panel. */
export interface Fact {
  key: string;
  text: string;
}

/** A ProblemDetail, with this app's own fields. */
interface Problem {
  title?: string;
  detail?: string;
  /** seat-taken, sold-out, limit-reached, hold-expired, not-yours, database-unavailable, ... */
  code?: string;
  seats?: string[];
  facts?: Fact[];
  errors?: { field: string; message: string }[];
}

export class ApiError extends Error {
  readonly status: number;
  readonly title: string;
  readonly detail: string;
  readonly traceId: string | null;
  readonly problem: Problem;

  constructor(status: number, title: string, detail: string, traceId: string | null, problem: Problem = {}) {
    super(detail || title);
    this.status = status;
    this.title = title;
    this.detail = detail;
    this.traceId = traceId;
    this.problem = problem;
  }
}

const calls: LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;

export function recentCalls(): LoggedCall[] {
  return calls;
}

export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

function log(call: LoggedCall) {
  calls.unshift(call);
  // Keep plenty, so that polling doesn't push the user's own calls out; the panel shows 20.
  if (calls.length > 200) calls.length = 200;
  listeners.forEach((l) => l());
}

export interface CallOptions {
  /** Polling: hidden from the request log unless "include polling" is on. */
  background?: boolean;
}

export async function api<T>(method: string, path: string, body?: unknown, options: CallOptions = {}): Promise<T> {
  const started = performance.now();
  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers: body === undefined ? { Accept: "application/json" } : { "Content-Type": "application/json", Accept: "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch (e) {
    log({ id: nextId++, method, path, status: null, durationMs: Math.round(performance.now() - started), traceId: null, at: Date.now(), background: !!options.background });
    throw new ApiError(0, "Network error", "the app could not be reached", null);
  }
  const traceId = response.headers.get("X-Trace-Id");
  log({ id: nextId++, method, path, status: response.status, durationMs: Math.round(performance.now() - started), traceId, at: Date.now(), background: !!options.background });
  const text = await response.text();
  const json = text ? safeJson(text) : null;
  if (!response.ok) {
    const problem = (json !== null && typeof json === "object" ? json : {}) as Problem;
    throw new ApiError(response.status, problem.title ?? response.statusText, problem.detail ?? text.slice(0, 300), traceId, problem);
  }
  return json as T;
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

export const get = <T,>(path: string, options?: CallOptions) => api<T>("GET", path, undefined, options);
export const post = <T,>(path: string, body?: unknown) => api<T>("POST", path, body ?? {});
export const put = <T,>(path: string, body: unknown) => api<T>("PUT", path, body);
export const del = <T,>(path: string) => api<T>("DELETE", path);
