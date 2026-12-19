import { ApiError } from "../logic/apiError";
import type { Problem } from "./types";

// The one place the page talks to the gateway. Every call is written down (method, path, status, duration, trace id) for
// "Behind the scenes": never a header or a body. Calls to the edge and the upload door aren't: their addresses are permissions.

export interface LoggedCall {
  id: number;
  method: string;
  path: string;
  status: number | null;
  durationMs: number;
  traceId: string | null;
  background: boolean;
}

/** As contracts/README.md has it: longer than the gateway's own limit, so its answer comes first. */
const DEADLINE_MS = 12_000;

export interface CallOptions {
  /** Asked again and again by the page itself: hidden in the log unless it failed or is wanted. */
  background?: boolean;
  /** Also when the page is closed, or somebody else sits down. */
  keepalive?: boolean;
  /** Idempotency-Key: the same one for every repeat of the same request. */
  key?: string;
}

const calls: LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;
export const recentCalls = () => calls;
export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
const tell = () => listeners.forEach((l) => l());

/** The gateway as one person (or nobody yet). Closed when somebody else takes over: no answer to one reaches the next. */
export class Client {
  readonly person: string | null;
  /** Called when nobody has this id any more, or nobody may be chosen. */
  onNobody: () => void = () => {};
  private readonly open = new AbortController();

  constructor(person: string | null) {
    this.person = person;
    calls.length = 0;
    tell();
  }

  close() {
    this.open.abort();
  }

  async call<T>(method: string, path: string, body?: unknown, { background = false, keepalive = false, key }: CallOptions = {}): Promise<T> {
    const headers: Record<string, string> = { Accept: "application/json" };
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (this.person) headers["X-Acting-As"] = this.person;
    if (key) headers["Idempotency-Key"] = key;
    const deadline = AbortSignal.timeout(DEADLINE_MS);
    const started = performance.now();
    let status: number | null = null;
    let traceId: string | null = null;
    let text: string | null = null;
    try {
      if (!keepalive) this.open.signal.throwIfAborted();
      const response = await fetch(path, {
        method, headers, keepalive, credentials: "omit",
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: keepalive ? deadline : AbortSignal.any([this.open.signal, deadline]),
      });
      traceId = response.headers.get("X-Trace-Id");
      text = await response.text();
      status = response.status;
    } catch {
      // No answer, or only half of one, which is none.
    }
    if (this.open.signal.aborted) throw new ApiError(0, "Dropped", "somebody else is here now", null, { code: "dropped" });
    const json = text === null ? undefined : parse(text);
    if (status !== null && status < 400 && json === undefined) status = null;
    calls.unshift({ id: nextId++, method, path, status, durationMs: Math.round(performance.now() - started), traceId, background });
    if (calls.length > 200) calls.length = 200; // the panel shows 20; live refresh mustn't push a person's own calls out
    tell();

    if (status === null) throw new ApiError(0, "No answer", "Benchreel didn't answer.", traceId);
    if (status >= 400) {
      const problem = (json !== null && typeof json === "object" ? json : {}) as Problem;
      if (this.person && status === 401) this.onNobody();
      throw new ApiError(status, problem.title ?? "Error", problem.detail ?? "", traceId, problem);
    }
    return json as T;
  }

  get = <T,>(path: string, options?: CallOptions) => this.call<T>("GET", path, undefined, options);
  post = <T,>(path: string, body?: unknown, options?: CallOptions) => this.call<T>("POST", path, body, options);
  put = <T,>(path: string, body: unknown, options?: CallOptions) => this.call<T>("PUT", path, body, options);
  delete = (path: string) => this.call<void>("DELETE", path);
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
