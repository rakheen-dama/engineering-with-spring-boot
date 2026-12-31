import type { Problem } from "./types.ts";

/** For "Behind the scenes": never a header or a body. */
export interface Call { method: string; path: string; status: number | null; durationMs: number; traceId: string | null }

/** contracts/README.md, "Timeouts". */
export const DEADLINE_MS = 5_000;

export class Failure extends Error {
  /** 0: nobody answered, or only half of an answer came. */
  readonly status: number;
  readonly problem: Problem;
  constructor(status: number, problem: Problem = {}) {
    super(problem.detail ?? (status === 0 ? "Dueslip didn't answer." : "Something went wrong on our side."));
    this.status = status;
    this.problem = problem;
  }
  get code() {
    return this.problem.code;
  }
  /** It may or may not have been done. */
  get unknown() {
    return this.status === 0 || this.status === 502 || this.status === 504;
  }
}

export async function ask<T>(method: string, path: string, body: unknown, signal: AbortSignal | undefined, log: (call: Call) => void): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const deadline = AbortSignal.timeout(DEADLINE_MS);
  const started = performance.now();
  let status = 0;
  let traceId: string | null = null;
  let json: unknown = null;
  try {
    const response = await fetch(path, { method, headers, credentials: "omit", cache: "no-store", body: body === undefined ? undefined : JSON.stringify(body), signal: signal ? AbortSignal.any([signal, deadline]) : deadline });
    traceId = response.headers.get("X-Trace-Id");
    const text = await response.text();
    try {
      json = JSON.parse(text);
      status = response.status;
    } catch {
      status = response.ok ? 0 : response.status; // a page where an answer should be
    }
  } catch {
    // No network, the deadline, or nobody waits for it any more.
  }
  if (!signal?.aborted) log({ method, path, status: status || null, durationMs: Math.round(performance.now() - started), traceId });
  if (status >= 200 && status < 300) return json as T;
  throw new Failure(status, json !== null && typeof json === "object" ? (json as Problem) : {});
}
