import { ApiError } from "../logic/apiError";
import type { Answer, Send } from "../recorder/send";
import type { Problem } from "./types";

// The one place the page talks to the gateway. Every call is written down (method, path, status, duration, trace id) for
// "Behind the scenes": never a header or a body.

export interface LoggedCall {
  id: number;
  method: string;
  path: string;
  status: number | null;
  durationMs: number;
  traceId: string | null;
  background: boolean;
}

/** contracts/README.md, "Timeouts". Saving and live updates bring their own. */
const DEADLINE_MS = 8_000;
export const POLL_DEADLINE_MS = 4_000;

const calls: LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;
export const recentCalls = () => calls;
export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
const tell = () => listeners.forEach((l) => l());

interface Request { method: string; path: string; as: string | null; body?: unknown; deadlineMs: number; background: boolean; signal?: AbortSignal }

/** Status 0: no answer, or only half of one, which is none. Never throws. */
async function ask({ method, path, as, body, deadlineMs, background, signal }: Request): Promise<{ status: number; json: unknown; traceId: string | null }> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (as) headers["X-Acting-As"] = as;
  const deadline = AbortSignal.timeout(deadlineMs);
  const started = performance.now();
  let status = 0;
  let traceId: string | null = null;
  let json: unknown;
  try {
    const response = await fetch(path, {
      method, headers, credentials: "omit", cache: "no-store", body: body === undefined ? undefined : JSON.stringify(body), signal: signal ? AbortSignal.any([signal, deadline]) : deadline,
    });
    traceId = response.headers.get("X-Trace-Id");
    json = parse(await response.text());
    status = response.status;
  } catch {
    // No network, the deadline, or somebody else took over.
  }
  if (!signal?.aborted) {
    calls.unshift({ id: nextId++, method, path, status: status || null, durationMs: Math.round(performance.now() - started), traceId, background });
    if (calls.length > 200) calls.length = 200; // the panel shows 20; what the page repeats mustn't push a person's own calls out
    tell();
  }
  return { status, json, traceId };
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

/** For the recorder: as the recording's athlete, whoever is chosen at the top. */
export const send: Send = async ({ method, path, as, body, deadlineMs }): Promise<Answer> => {
  const { status, json } = await ask({ method, path, as, body, deadlineMs, background: method === "POST" });
  return { status, json: json !== null && typeof json === "object" ? (json as Record<string, unknown>) : null };
};

export interface CallOptions {
  /** Asked again and again by the page itself: hidden in the log unless it failed or is wanted. */
  background?: boolean;
  deadlineMs?: number;
}

/** The gateway as one person (or nobody yet). Closed when somebody else takes over: no answer to one reaches the next. */
export class Client {
  readonly person: string | null;
  private readonly open = new AbortController();

  constructor(person: string | null) {
    this.person = person;
    calls.length = 0;
    tell();
  }

  close() {
    this.open.abort();
  }

  async call<T>(method: string, path: string, body?: unknown, { background = false, deadlineMs = DEADLINE_MS }: CallOptions = {}): Promise<T> {
    const { signal } = this.open;
    const { status, json, traceId } = await ask({ method, path, as: this.person, body, deadlineMs, background, signal });
    if (signal.aborted) throw new ApiError(0, "Dropped", "somebody else is here now", null, { code: "dropped" });
    if (status === 0 || (status < 400 && json === undefined)) throw new ApiError(0, "No answer", "Fellmark didn't answer. Is there a signal?", traceId);
    if (status >= 400) {
      const problem = (json !== null && typeof json === "object" ? json : {}) as Problem;
      throw new ApiError(status, problem.title ?? "Error", problem.detail ?? "", traceId, problem);
    }
    return json as T;
  }

  get = <T,>(path: string, options?: CallOptions) => this.call<T>("GET", path, undefined, options);
}
