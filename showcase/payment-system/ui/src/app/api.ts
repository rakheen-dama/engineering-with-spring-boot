import type { Problem, Session } from "./types";

// The one place the UI talks to the backend. Every call is logged (method, path, status, duration and the trace id
// from the X-Trace-Id header) for the "Behind the scenes" panel; never a body. A change carries the CSRF token, and
// one answer that the session is gone ends it for the whole page.

export interface LoggedCall {
  id: number;
  method: string;
  path: string;
  status: number | null;
  durationMs: number;
  traceId: string | null;
  background: boolean;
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

  get code(): string | undefined {
    return this.problem.code;
  }
}

const calls: LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;
let running = new AbortController();

export const recentCalls = () => calls;

export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

function log(call: Omit<LoggedCall, "id">) {
  calls.unshift({ id: nextId++, ...call });
  // Keep plenty, so that live refresh doesn't push the user's own calls out; the panel shows 20.
  if (calls.length > 200) calls.length = 200;
  listeners.forEach((l) => l());
}

/** Another user, or none: no answer to a question of the last one may still arrive, and their requests aren't shown. */
export function forgetEverything() {
  running.abort();
  running = new AbortController();
  calls.length = 0;
  listeners.forEach((l) => l());
}

type SessionDoubt = "not-signed-in" | "wrong-role";
let inDoubt: (code: SessionDoubt) => void = () => {};

/** Called when an answer says that nobody, or somebody else, is signed in (a session that ran out, another tab). */
export function onSessionInDoubt(handler: (code: SessionDoubt) => void) {
  inDoubt = handler;
}

const csrfToken = () => {
  const found = document.cookie.split("; ").find((c) => c.startsWith("XSRF-TOKEN="));
  return found ? decodeURIComponent(found.slice("XSRF-TOKEN=".length)) : null;
};

export interface CallOptions {
  /** Live refresh: hidden from the request log unless asked for. */
  background?: boolean;
}

async function send<T>(method: string, path: string, body: unknown, background: boolean): Promise<T> {
  const signal = running.signal;
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (method !== "GET") headers["X-XSRF-TOKEN"] = csrfToken() ?? "";
  const started = performance.now();
  let status: number | null = null;
  let traceId: string | null = null;
  let text: string;
  let response: Response;
  try {
    response = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal });
    status = response.status;
    traceId = response.headers.get("X-Trace-Id");
    text = await response.text();
  } catch {
    if (signal.aborted) throw new ApiError(0, "Canceled", "another user signed in or out", null, { code: "aborted" });
    log({ method, path, status, durationMs: Math.round(performance.now() - started), traceId, background });
    throw new ApiError(0, "No answer", "Copperbell could not be reached", traceId);
  }
  log({ method, path, status, durationMs: Math.round(performance.now() - started), traceId, background });
  const json = parse(text);
  if (!response.ok) {
    const problem = (json !== null && typeof json === "object" ? json : {}) as Problem;
    const error = new ApiError(response.status, problem.title ?? response.statusText, problem.detail ?? "", traceId, problem);
    if (problem.code === "not-signed-in" || problem.code === "wrong-role") inDoubt(problem.code);
    throw error;
  }
  return json as T;
}

export async function api<T>(method: string, path: string, body?: unknown, options: CallOptions = {}): Promise<T> {
  const background = options.background ?? false;
  if (method !== "GET" && !csrfToken()) await handOutCsrfToken();
  try {
    return await send<T>(method, path, body, background);
  } catch (e) {
    // The token changes with the session. A request refused for it has done nothing, so it can be sent again.
    if (method === "GET" || !(e instanceof ApiError) || e.code !== "csrf") throw e;
    await handOutCsrfToken();
    return send<T>(method, path, body, background);
  }
}

/** GET /api/session sets the XSRF-TOKEN cookie, signed in or not. */
const handOutCsrfToken = () => send<Session>("GET", "/api/session", undefined, true).then(() => {}, () => {});

function parse(text: string): unknown {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

export const get = <T,>(path: string, options?: CallOptions) => api<T>("GET", path, undefined, options);
export const post = <T,>(path: string, body?: unknown) => api<T>("POST", path, body);
export const put = <T,>(path: string, body: unknown) => api<T>("PUT", path, body);
export const del = <T,>(path: string) => api<T>("DELETE", path);

/** A path with its query; empty values are left out. */
export function url(path: string, query: Record<string, string | number | null | undefined>): string {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) if (value !== null && value !== undefined && value !== "") params.set(key, String(value));
  const text = params.toString();
  return text ? `${path}?${text}` : path;
}
