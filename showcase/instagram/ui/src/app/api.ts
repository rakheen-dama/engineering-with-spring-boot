import { ApiError } from "../logic/apiError";
import { ask, type Call } from "../logic/http";
import type { Problem } from "./types";

// The one place the page talks to the gateway. Every call is written down for "Behind the scenes". What goes to the edge and the
// upload door isn't: an upload's address is a permission.

export interface LoggedCall extends Call { id: number }

let calls: readonly LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;
export const recentCalls = () => calls;
export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
function log(call: Call) {
  calls = [{ ...call, id: nextId++ }, ...calls].slice(0, 200); // the panel shows 20; what the page repeats mustn't push a person's own calls out
  listeners.forEach((l) => l());
}

/** `background`: the page asks by itself, again and again. */
export interface Options { background?: boolean; key?: string }

/** The gateway as one person (or nobody yet). Closed when somebody else takes over: no answer to one reaches the next. */
export class Client {
  readonly person: string | null;
  private readonly open = new AbortController();

  constructor(person: string | null) {
    this.person = person;
    calls = [];
  }

  close() {
    this.open.abort();
  }

  async call<T>(method: string, path: string, body?: unknown, { background = false, key }: Options = {}): Promise<T> {
    const { status, json } = await ask({ method, path, as: this.person, body, key, signal: this.open.signal }, (call) => log({ ...call, background }));
    if (this.open.signal.aborted) throw new ApiError(0, { code: "dropped" });
    if (status === 0 || status >= 400) throw new ApiError(status, json !== null && typeof json === "object" ? (json as Problem) : {});
    return json as T;
  }

  get = <T,>(path: string, background = false) => this.call<T>("GET", path, undefined, { background });
  post = <T,>(path: string, body?: unknown, options?: Options) => this.call<T>("POST", path, body, options);
  put = <T,>(path: string, body?: unknown, options?: Options) => this.call<T>("PUT", path, body, options);
  delete = <T,>(path: string) => this.call<T>("DELETE", path);
}
