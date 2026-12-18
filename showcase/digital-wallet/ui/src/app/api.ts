import type { Problem } from "./types";

// The one place the UI talks to the backend. Every call is logged (method, path, status, duration and the trace id from
// X-Trace-Id) for the "Behind the scenes" panel: never a header or a body, since X-Acting-As opens an account.

export interface LoggedCall {
  id: number;
  method: string;
  path: string;
  status: number | null;
  durationMs: number;
  traceId: string | null;
  background: boolean;
  quiet: boolean;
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

  /** Somebody else is acting now: nobody waits for this one any more. */
  get aborted(): boolean {
    return this.problem.code === "aborted";
  }

  /**
   * Nobody has said what happened to the request, so it may have been done (contracts/README.md, "Idempotency keys"). Only
   * a refusal of Pennywell's own says that it wasn't: a 500 can come after the money has moved.
   */
  get noAnswer(): boolean {
    return !this.aborted && !(this.status >= 400 && this.status < 500 && this.code);
  }
}

const calls: LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;

// Who is acting, and what is under way for them. They change together, so no answer to one person reaches the next.
let acting: string | null = null;
let theirs = new AbortController();

export const recentCalls = () => calls;

export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

/** From now on as somebody else (a user id or `operator`), or nobody. Drops every request under way, and the log. */
export function actAs(who: string | null) {
  theirs.abort();
  theirs = new AbortController();
  acting = who;
  calls.length = 0;
  listeners.forEach((l) => l());
}

let gone: () => void = () => {};
/** Called when an answer says that nobody has this user id, or that nobody may be chosen. */
export function onNobody(handler: () => void) {
  gone = handler;
}

export interface CallOptions {
  /** Live refresh: hidden from the request log unless it fails or is asked for. */
  background?: boolean;
  /** Also hidden when it fails: something else says so already. */
  quiet?: boolean;
  key?: string;
}

/** Longer than the gateway's 25 s, so its answer comes first. */
const DEADLINE_MS = 30_000;

export interface Answer<T> {
  status: number;
  body: T;
}

export async function call<T>(method: string, path: string, body?: unknown, options: CallOptions = {}): Promise<Answer<T>> {
  const mine = theirs.signal;
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (acting) headers["X-Acting-As"] = acting;
  if (options.key) headers["Idempotency-Key"] = options.key;
  const started = performance.now();
  let status: number | null = null;
  let traceId: string | null = null;
  let text: string | null = null;
  try {
    const response = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      credentials: "omit",
      signal: AbortSignal.any([mine, AbortSignal.timeout(DEADLINE_MS)]),
    });
    status = response.status;
    traceId = response.headers.get("X-Trace-Id");
    text = await response.text();
  } catch {
    // No answer, or only half of one.
  }
  if (mine.aborted) throw new ApiError(0, "Canceled", "somebody else is acting now", null, { code: "aborted" });
  const json = text === null ? undefined : parse(text);
  const whole = status !== null && text !== null && (status >= 400 || json !== undefined);
  // Half an answer is none: the log says the same as the page.
  calls.unshift({ id: nextId++, method, path, status: whole ? status : null, durationMs: Math.round(performance.now() - started), traceId, background: options.background ?? false, quiet: options.quiet ?? false });
  // Keep plenty, so that live refresh doesn't push the person's own calls out; the panel shows 20.
  if (calls.length > 200) calls.length = 200;
  listeners.forEach((l) => l());

  if (status === null || !whole) throw new ApiError(0, "No answer", "Pennywell could not be reached", traceId);
  if (status >= 400) {
    const problem = (json !== null && typeof json === "object" ? json : {}) as Problem;
    if (acting && status === 401 && (problem.code === "person-unknown" || problem.code === "not-signed-in")) gone();
    throw new ApiError(status, problem.title ?? "Error", problem.detail ?? "", traceId, problem);
  }
  return { status, body: json as T };
}

/** undefined when it is no JSON; nothing at all is null. */
function parse(text: string): unknown {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

export const get = async <T,>(path: string, options?: CallOptions) => (await call<T>("GET", path, undefined, options)).body;
export const post = async <T,>(path: string, body?: unknown) => (await call<T>("POST", path, body)).body;
export const put = async <T,>(path: string, body: unknown) => (await call<T>("PUT", path, body)).body;

/** A path with its query; empty values are left out. */
export function url(path: string, query: Record<string, string | number | null | undefined>): string {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) if (value !== null && value !== undefined && value !== "") params.set(key, String(value));
  const text = params.toString();
  return text ? `${path}?${text}` : path;
}
