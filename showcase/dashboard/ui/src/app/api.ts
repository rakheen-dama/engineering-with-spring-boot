import type { Problem } from "./types";

// The one place the UI talks to the dashboard. Every call is logged (method, path, status, duration) for the "Behind
// the scenes" panel. Calls that change something carry X-Showcase-Dashboard: 1, which the dashboard requires (with
// its own Origin, which the browser adds) before it runs anything. Errors are RFC 9457 ProblemDetails.

export interface LoggedCall {
  id: number;
  method: string;
  path: string;
  status: number | null;
  durationMs: number;
  at: number;
  background: boolean;
}

export class ApiError extends Error {
  readonly problem: Problem;

  constructor(problem: Problem) {
    super(problem.detail || problem.title);
    this.problem = problem;
  }

  get status() {
    return this.problem.status;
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
  if (calls.length > 200) calls.length = 200;
  listeners.forEach((l) => l());
}

async function call<T>(method: string, path: string, body: unknown, background: boolean): Promise<T> {
  const started = performance.now();
  const headers: Record<string, string> = { Accept: "application/json, text/markdown;q=0.9" };
  if (method !== "GET") {
    headers["Content-Type"] = "application/json";
    headers["X-Showcase-Dashboard"] = "1";
  }
  let response: Response;
  try {
    response = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    log({ id: nextId++, method, path, status: null, durationMs: Math.round(performance.now() - started), at: Date.now(), background });
    throw new ApiError({ status: 0, title: "Network error", detail: "the dashboard could not be reached" });
  }
  log({ id: nextId++, method, path, status: response.status, durationMs: Math.round(performance.now() - started), at: Date.now(), background });
  const text = await response.text();
  if (!response.ok) {
    let problem: Problem = { status: response.status, title: response.statusText, detail: text.slice(0, 300) };
    try {
      problem = { ...problem, ...JSON.parse(text) };
    } catch {
      /* not JSON */
    }
    throw new ApiError(problem);
  }
  const type = response.headers.get("Content-Type") ?? "";
  return (type.includes("json") ? JSON.parse(text) : text) as T;
}

export const get = <T,>(path: string, background = false) => call<T>("GET", path, undefined, background);
export const post = <T,>(path: string, body: unknown = {}) => call<T>("POST", path, body, false);
